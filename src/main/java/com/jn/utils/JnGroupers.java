package com.jn.utils;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.StringJoiner;
import java.util.function.Function;

import com.ccp.constants.CcpOtherConstants;
import com.ccp.decorators.CcpFieldName;
import com.ccp.decorators.CcpJsonFieldName;
import com.ccp.decorators.CcpJsonRepresentation;
import com.ccp.especifications.db.bulk.CcpBulkEntityOperationType;
import com.ccp.especifications.db.bulk.CcpBulkItem;
import com.ccp.especifications.db.bulk.CcpBulkScriptedUpdateFields;
import com.ccp.especifications.db.utils.entity.CcpEntity;
import com.ccp.especifications.db.utils.entity.decorators.engine.CcpEntityMetaData;
import com.ccp.especifications.db.utils.entity.decorators.enums.CcpEntityPhase;
import com.jn.business.grouper.JnBusinessGetGroup;
import com.jn.db.bulk.JnExecuteBulkOperation;
import com.jn.entities.JnEntityGrouper;

/**
 * Writes the children of the groups of {@code JnEntityGrouper}, on the side given (the main grouper or its twin). Each
 * group is a single record that keeps only the ids of its children (or their JSON texts), or, in a group of counters
 * ({@code @CcpEntityGrouperChildCounter}), a single JSON text with one counter per key. {@code childCount} is the size
 * of the {@code child} list, but in a group of counters, where it is the number of keys. The writes are atomic scripts run by the database
 * ({@code scriptedUpdate}): two children changing the same group at the same time are applied one after the other, and
 * none overwrites the other. Nothing is read before writing.
 */
public final class JnGroupers {

	/** The pieces of the text of the counters of a group. */
	enum CountersText implements CcpJsonFieldName {
		/** The start of the text. */
		START { public String getValue() { return "{"; } },
		/** The end of the text. */
		END { public String getValue() { return "}"; } },
		/** What separates the counters. */
		SEPARATOR { public String getValue() { return ","; } },
		/** A key and its counter. */
		COUNTER { public String getValue() { return "\"%s\":%d"; } },
	}

	/** The scripts run over a group, and their parameters. */
	enum Scripts implements CcpJsonFieldName {
		/**
		 * The default count of the children, part of every script but {@code incrementCounter} and {@code addToCounters}: the size of the
		 * {@code child} list.
		 */
		childCountIsTheSizeOfChild {
			public String getValue() {
				return "ctx._source.childCount = ctx._source.child.size(); ";
			}
		},
		/** Adds each child id that is not there yet and recounts; keeps the parent values. */
		addChildren {
			public String getValue() {
				return "for (def childId : params.childIds) { if (false == ctx._source.child.contains(childId)) { ctx._source.child.add(childId); } } "
						+ childCountIsTheSizeOfChild.getValue()
						+ "ctx._source.parentJson = params.parentJson;";
			}
		},
		/** Adds the child id when it is not there yet and recounts; keeps the parent values. */
		addChild {
			public String getValue() {
				return "if (false == ctx._source.child.contains(params.childId)) { ctx._source.child.add(params.childId); } "
						+ childCountIsTheSizeOfChild.getValue()
						+ "ctx._source.parentJson = params.parentJson;";
			}
		},
		/**
		 * Adds the child at the end, even when an equal one is already there (a history), drops the oldest ones beyond
		 * {@code maxChildren} and recounts; keeps the parent values.
		 */
		appendChildKeepingTheLast {
			public String getValue() {
				return "ctx._source.child.add(params.childId); "
						+ "while (ctx._source.child.size() > params.maxChildren) { ctx._source.child.remove(0); } "
						+ childCountIsTheSizeOfChild.getValue()
						+ "ctx._source.parentJson = params.parentJson;";
			}
		},
		/** Removes the child id; deletes the group left empty; creates nothing when the group does not exist. */
		removeChild {
			public String getValue() {
				return "if (ctx._source.child == null) { ctx.op = 'none'; } "
						+ "else { ctx._source.child.removeIf(c -> c == params.childId); "
						+ "if (ctx._source.child.isEmpty()) { ctx.op = 'delete'; } "
						+ "else { " + childCountIsTheSizeOfChild.getValue() + "} }";
			}
		},
		/** Removes each child of {@code childIds}; deletes the group left empty; creates nothing when the group does not exist. */
		removeChildren {
			public String getValue() {
				return "if (ctx._source.child == null) { ctx.op = 'none'; } "
						+ "else { ctx._source.child.removeIf(c -> params.childIds.contains(c)); "
						+ "if (ctx._source.child.isEmpty()) { ctx.op = 'delete'; } "
						+ "else { " + childCountIsTheSizeOfChild.getValue() + "} }";
			}
		},
		/**
		 * Takes out every child that contains all the texts of {@code childKeys} (every version of the same record);
		 * deletes the group left empty; creates nothing when the group does not exist.
		 */
		removeChildByKeys {
			public String getValue() {
				return "if (ctx._source.child == null) { ctx.op = 'none'; } "
						+ "else { def kept = new ArrayList(); "
						+ "for (def c : ctx._source.child) { boolean sameRecord = true; "
						+ "for (def k : params.childKeys) { if (c.indexOf(k) < 0) { sameRecord = false; } } "
						+ "if (false == sameRecord) { kept.add(c); } } "
						+ "ctx._source.child = kept; "
						+ "if (ctx._source.child.isEmpty()) { ctx.op = 'delete'; } "
						+ "else { " + childCountIsTheSizeOfChild.getValue() + "} }";
			}
		},
		/**
		 * Takes out every child that contains all the texts of {@code childKeys} (the earlier version of the same record),
		 * adds the child and recounts; keeps the parent values.
		 */
		replaceChild {
			public String getValue() {
				return "def kept = new ArrayList(); "
						+ "for (def c : ctx._source.child) { boolean sameRecord = true; "
						+ "for (def k : params.childKeys) { if (c.indexOf(k) < 0) { sameRecord = false; } } "
						+ "if (false == sameRecord) { kept.add(c); } } "
						+ "kept.add(params.childId); "
						+ "ctx._source.child = kept; "
						+ childCountIsTheSizeOfChild.getValue()
						+ "ctx._source.parentJson = params.parentJson;";
			}
		},
		/**
		 * Adds 1 to the counter of {@code counterKey} in the only child of the group, a JSON text of counters
		 * ({@code {"key":count,...}}), and keeps the parent values. The exception to {@code childCountIsTheSizeOfChild}:
		 * {@code childCount} is the number of keys, 1 more when the key enters the text. Painless does not parse JSON, so
		 * the text is changed as text: the counter of the key is the digits after {@code "key":} (a key holds no quote).
		 */
		incrementCounter {
			public String getValue() {
				return "String key = '\"' + params.counterKey + '\":'; "
						+ "String counters = ctx._source.child[0]; "
						+ "int keyStart = counters.indexOf(key); "
						+ "if (keyStart < 0) { "
						+ "String separator = counters.length() > 2 ? ',' : ''; "
						+ "ctx._source.child[0] = counters.substring(0, counters.length() - 1) + separator + key + '1}'; "
						+ "ctx._source.childCount = ctx._source.childCount + 1; } "
						+ "else { "
						+ "int countStart = keyStart + key.length(); "
						+ "int countEnd = countStart; "
						+ "while (countEnd < counters.length() && Character.isDigit(counters.charAt(countEnd))) { countEnd++; } "
						+ "int count = Integer.parseInt(counters.substring(countStart, countEnd)); "
						+ "ctx._source.child[0] = counters.substring(0, countStart) + (count + 1) + counters.substring(countEnd); } "
						+ "ctx._source.parentJson = params.parentJson;";
			}
		},
		/**
		 * Adds to the counters of the only child of the group, a JSON text of counters ({@code {"key":count,...}}), the
		 * deltas of {@code counterDeltas} (key: amount, positive or negative): a key whose counter reaches 0 leaves the
		 * text, {@code childCount} is the number of keys, and the group left with no key is deleted (a group that did not
		 * exist and gets no key is not created). Painless does not parse JSON, so the text is read as text: each key is
		 * between quotes (a key holds no quote) and its counter is the digits after {@code "key":}.
		 */
		addToCounters {
			public String getValue() {
				return "String counters = ctx._source.child[0]; "
						+ "Map countByKey = new LinkedHashMap(); "
						+ "int keyStart = counters.indexOf('\"'); "
						+ "while (keyStart >= 0) { "
						+ "int keyEnd = counters.indexOf('\"', keyStart + 1); "
						+ "int countStart = keyEnd + 2; "
						+ "int countEnd = countStart; "
						+ "while (countEnd < counters.length() && Character.isDigit(counters.charAt(countEnd))) { countEnd++; } "
						+ "countByKey.put(counters.substring(keyStart + 1, keyEnd), Integer.parseInt(counters.substring(countStart, countEnd))); "
						+ "keyStart = counters.indexOf('\"', countEnd); } "
						+ "for (def delta : params.counterDeltas.entrySet()) { "
						+ "int count = countByKey.containsKey(delta.getKey()) ? countByKey.get(delta.getKey()) : 0; "
						// the parameters arrive through JSON, where a number may come as 1.0
						+ "count = count + ((Number) delta.getValue()).intValue(); "
						+ "if (count > 0) { countByKey.put(delta.getKey(), count); } "
						+ "else { countByKey.remove(delta.getKey()); } } "
						+ "if (countByKey.isEmpty()) { "
						+ "if (ctx._source.childCount == 0) { ctx.op = 'none'; } else { ctx.op = 'delete'; } } "
						+ "else { "
						+ "StringBuilder newCounters = new StringBuilder('{'); "
						+ "for (def counter : countByKey.entrySet()) { "
						+ "if (newCounters.length() > 1) { newCounters.append(','); } "
						+ "newCounters.append('\"').append(counter.getKey()).append('\":').append(counter.getValue()); } "
						+ "newCounters.append('}'); "
						+ "ctx._source.child[0] = newCounters.toString(); "
						+ "ctx._source.childCount = countByKey.size(); "
						+ "ctx._source.parentJson = params.parentJson; }";
			}
		},
		/**
		 * As {@code incrementCounter}, but each item of {@code keyGroups} adds 1 to its {@code preferredKey}, which first
		 * takes over the active counters of its {@code otherKeys} (the keys that stand for the same record, which leave
		 * the active part): the counter of the key is the greatest of them plus 1, since they count the same records. An
		 * item with any key in the inactive part ({@code child[1]}, see {@code deactivateCounterKeys}) counts nothing.
		 * The caller chooses the key (since 2026-12-10, so that a group created at the turn of a period counts under the
		 * right key at once); a key replaced at the same moment by another script is taken over by the next counting.
		 */
		incrementPreferredCounter {
			public String getValue() {
				return TWO_SIDED_COUNTERS_FUNCTIONS
						+ READ_BOTH_SIDES
						+ "for (def keyGroup : params.keyGroups) { "
						+ "boolean anyInactive = inactive.containsKey(keyGroup.preferredKey); "
						+ "for (def otherKey : keyGroup.otherKeys) { if (inactive.containsKey(otherKey)) { anyInactive = true; } } "
						+ "if (anyInactive) { continue; } "
						+ "int count = countOf(active, keyGroup.preferredKey); "
						+ "for (def otherKey : keyGroup.otherKeys) { "
						+ "if (active.containsKey(otherKey)) { count = (int) Math.max(count, (int) active.remove(otherKey)); } } "
						+ "active.put(keyGroup.preferredKey, count + 1); } "
						+ WRITE_BOTH_SIDES;
			}
		},
		/**
		 * Replaces the keys of {@code fromKeys} by the keys of {@code toKeys}: each key of {@code toKeys} gets the greatest
		 * of its own counter and the counters of {@code fromKeys} (the keys count the same records, so they are not added
		 * up), and the keys of {@code fromKeys} leave. With {@code keepZero} (a key that stands for others goes in), the
		 * replacement happens in the inactive part when some key of {@code fromKeys} is there, otherwise in the active part,
		 * where a key of {@code toKeys} enters even at 0 (the group is created when it does not exist). Without it (the key
		 * goes out), the replacement happens in both parts, a key at 0 does not enter and nothing changes when no key of
		 * {@code fromKeys} is in the group. {@code childCount} is the number of active keys.
		 */
		replaceCounterKeys {
			public String getValue() {
				return TWO_SIDED_COUNTERS_FUNCTIONS
						+ READ_BOTH_SIDES
						+ "boolean changed = false; "
						+ "if (params.keepZero) { "
						+ "boolean inInactive = false; "
						+ "for (def fromKey : params.fromKeys) { if (inactive.containsKey(fromKey)) { inInactive = true; } } "
						+ "if (inInactive) { changed = replaceIn(inactive, params.fromKeys, params.toKeys, true); } "
						+ "else { changed = replaceIn(active, params.fromKeys, params.toKeys, true); } } "
						+ "else { "
						+ "boolean changedTheActive = replaceIn(active, params.fromKeys, params.toKeys, false); "
						+ "boolean changedTheInactive = replaceIn(inactive, params.fromKeys, params.toKeys, false); "
						+ "changed = changedTheActive || changedTheInactive; } "
						+ "if (changed == false) { ctx.op = 'none'; } "
						+ "else { " + WRITE_BOTH_SIDES + " }";
			}
		},
		/**
		 * Takes the keys of {@code keys} out of the active part of the group to its inactive part ({@code child[1]}), with
		 * their counters: they stop counting and are not read with the active ones. When none of them ends in the inactive
		 * part (the record never counted), {@code tombstoneKey} enters it at 0, so that the record does not start counting
		 * while it is inactive. The group is created when it does not exist.
		 */
		deactivateCounterKeys {
			public String getValue() {
				return TWO_SIDED_COUNTERS_FUNCTIONS
						+ READ_BOTH_SIDES
						+ "moveKeys(active, inactive, params.keys); "
						+ "boolean anyInactive = false; "
						+ "for (def key : params.keys) { if (inactive.containsKey(key)) { anyInactive = true; } } "
						+ "if (anyInactive == false) { inactive.put(params.tombstoneKey, 0); } "
						+ WRITE_BOTH_SIDES;
			}
		},
		/**
		 * Brings the keys of {@code keys} back from the inactive part of the group to the active part, with their counters
		 * (the greatest, when the key is in both): they count again. Nothing changes when none of them is inactive.
		 */
		reactivateCounterKeys {
			public String getValue() {
				return TWO_SIDED_COUNTERS_FUNCTIONS
						+ READ_BOTH_SIDES
						+ "boolean moved = moveKeys(inactive, active, params.keys); "
						+ "if (moved == false) { ctx.op = 'none'; } "
						+ "else { " + WRITE_BOTH_SIDES + " }";
			}
		},
		/** Takes the keys of {@code keys} out of both parts of the group. Nothing changes when none of them is there. */
		removeCounterKeys {
			public String getValue() {
				return TWO_SIDED_COUNTERS_FUNCTIONS
						+ READ_BOTH_SIDES
						+ "boolean removed = false; "
						+ "for (def key : params.keys) { "
						+ "if (active.remove(key) != null) { removed = true; } "
						+ "if (inactive.remove(key) != null) { removed = true; } } "
						+ "if (removed == false) { ctx.op = 'none'; } "
						+ "else { " + WRITE_BOTH_SIDES + " }";
			}
		},
		/** Parameter: the items of {@code incrementPreferredCounter}, each one a {@code preferredKey} and its {@code otherKeys}. */
		keyGroups,
		/** Field of an item of {@code keyGroups}: the key counted. */
		preferredKey,
		/** Field of an item of {@code keyGroups}: the keys of the same record, whose counters {@code preferredKey} takes over. */
		otherKeys,
		/** Parameter: the keys that leave the group ({@code replaceCounterKeys}). */
		fromKeys,
		/** Parameter: the keys that take the place of {@code fromKeys}. */
		toKeys,
		/** Parameter: whether a key of {@code toKeys} enters at 0 and the group is created when it does not exist. */
		keepZero,
		/** Parameter: the keys deactivated, reactivated or removed. */
		keys,
		/** Parameter: the key that enters the inactive part at 0 when none of {@code keys} is there. */
		tombstoneKey,
		/** Parameter: the id of the child being added or removed. */
		childId,
		/** Parameter: the ids of the children being added or removed. */
		childIds,
		/** Parameter: the key of the counter being incremented. */
		counterKey,
		/** Parameter: the amount added to the counter of each key (negative to subtract). */
		counterDeltas,
		/** Parameter: the most children a history keeps. */
		maxChildren,
		/** Parameter: the texts that only the children of the same record contain. */
		childKeys,
		/** Parameter: the values the parent id came from. */
		parentJson,
	}

	/**
	 * Painless functions of the scripts over a group of counters with two parts: {@code child[0]}, the active counters, the
	 * only ones read ({@link #getCounters}), and {@code child[1]}, the inactive ones (the records that stopped counting).
	 * Painless does not parse JSON, so each text is read as text: each key is between quotes (a key holds no quote) and its
	 * counter is the digits after {@code "key":}. Declared at the start of each script, as Painless requires.
	 */
	private static final String TWO_SIDED_COUNTERS_FUNCTIONS =
			"Map parseCounters(def text) { "
			+ "Map countByKey = new LinkedHashMap(); "
			+ "if (text == null) { return countByKey; } "
			+ "String counters = text; "
			+ "int keyStart = counters.indexOf('\"'); "
			+ "while (keyStart >= 0) { "
			+ "int keyEnd = counters.indexOf('\"', keyStart + 1); "
			+ "int countStart = keyEnd + 2; "
			+ "int countEnd = countStart; "
			+ "while (countEnd < counters.length() && Character.isDigit(counters.charAt(countEnd))) { countEnd++; } "
			+ "countByKey.put(counters.substring(keyStart + 1, keyEnd), Integer.parseInt(counters.substring(countStart, countEnd))); "
			+ "keyStart = counters.indexOf('\"', countEnd); } "
			+ "return countByKey; } "
			+ "String writeCounters(Map countByKey) { "
			+ "StringBuilder text = new StringBuilder('{'); "
			+ "for (def counter : countByKey.entrySet()) { "
			+ "if (text.length() > 1) { text.append(','); } "
			+ "text.append('\"').append(counter.getKey()).append('\":').append(counter.getValue()); } "
			+ "text.append('}'); "
			+ "return text.toString(); } "
			+ "int countOf(Map countByKey, def key) { return countByKey.containsKey(key) ? (int) countByKey.get(key) : 0; } "
			+ "boolean replaceIn(Map countByKey, def fromKeys, def toKeys, boolean keepZero) { "
			+ "boolean found = false; "
			+ "int replaced = 0; "
			+ "for (def fromKey : fromKeys) { "
			+ "if (countByKey.containsKey(fromKey)) { found = true; replaced = (int) Math.max(replaced, (int) countByKey.remove(fromKey)); } } "
			+ "if (found == false && keepZero == false) { return false; } "
			+ "for (def toKey : toKeys) { "
			+ "int kept = (int) Math.max(countOf(countByKey, toKey), replaced); "
			+ "if (kept > 0 || keepZero) { countByKey.put(toKey, kept); } } "
			+ "return true; } "
			+ "boolean moveKeys(Map from, Map to, def keys) { "
			+ "boolean moved = false; "
			+ "for (def key : keys) { "
			+ "if (from.containsKey(key)) { int count = (int) from.remove(key); to.put(key, (int) Math.max(countOf(to, key), count)); moved = true; } } "
			+ "return moved; } ";

	/** Start of the body of the scripts with two parts: both parts of the group, parsed. */
	private static final String READ_BOTH_SIDES =
			"Map active = parseCounters(ctx._source.child[0]); "
			+ "Map inactive = parseCounters(ctx._source.child.size() > 1 ? ctx._source.child[1] : null); ";

	/**
	 * End of the body of the scripts with two parts: both parts written back (the inactive one only when it exists or
	 * has keys), {@code childCount} as the number of active keys, and the parent values.
	 */
	private static final String WRITE_BOTH_SIDES =
			"ctx._source.child[0] = writeCounters(active); "
			+ "if (ctx._source.child.size() > 1) { ctx._source.child[1] = writeCounters(inactive); } "
			+ "else if (inactive.isEmpty() == false) { ctx._source.child.add(writeCounters(inactive)); } "
			+ "ctx._source.childCount = active.size(); "
			+ "ctx._source.parentJson = params.parentJson;";

	/** How many groups are written at a time. */
	static final int BULK_SIZE = 1_000;

	private JnGroupers() {}

	/**
	 * The key of a group.
	 * @param parentName the kind of group
	 * @param childName the name of the entity of the children
	 * @param parentId the parent id
	 * @return the key: parent id, parent name and child name
	 */
	public static CcpJsonRepresentation getGroupKey(String parentName, String childName, String parentId) {
		CcpJsonRepresentation keyWithParentId = CcpOtherConstants.EMPTY_JSON.put(JnEntityGrouper.Fields.parentId, parentId);
		CcpJsonRepresentation keyWithParentName = keyWithParentId.put(JnEntityGrouper.Fields.parentName, parentName);
		CcpJsonRepresentation groupKey = keyWithParentName.put(JnEntityGrouper.Fields.childName, childName);
		return groupKey;
	}

	/**
	 * A side of the grouper.
	 * @param twinSide whether the twin side is wanted
	 * @return the main grouper or its twin
	 */
	public static CcpEntity getGrouper(boolean twinSide) {
		CcpEntityPhase side = twinSide ? CcpEntityPhase.twinEntity : CcpEntityPhase.mainEntity;
		CcpEntity grouper = side.getEntity(JnEntityGrouper.ENTITY);
		return grouper;
	}

	/**
	 * Reads a group on one side of the grouper, through the common read of the groups ({@code JnBusinessGetGroup}).
	 * @param twinSide whether the twin side is the one read
	 * @param parentName the kind of group
	 * @param childName the name of the entity of the children
	 * @param parentId the parent id
	 * @return the group, or an empty json when it does not exist on that side
	 */
	public static CcpJsonRepresentation getGroup(boolean twinSide, String parentName, String childName, String parentId) {
		CcpJsonRepresentation groupKey = getGroupKey(parentName, childName, parentId);
		CcpEntityPhase side = twinSide ? CcpEntityPhase.twinEntity : CcpEntityPhase.mainEntity;
		CcpJsonRepresentation groupKeyAndSide = groupKey.put(JnBusinessGetGroup.Fields.side, side.name());
		CcpJsonRepresentation group = JnBusinessGetGroup.INSTANCE.execute(groupKeyAndSide);
		return group;
	}

	/**
	 * The children of a group on one side of the grouper (see {@link #getGroup}).
	 * @param twinSide whether the twin side is the one read
	 * @param parentName the kind of group
	 * @param childName the name of the entity of the children
	 * @param parentId the parent id
	 * @return the ids of the children, empty when the group does not exist on that side
	 */
	public static List<String> getChildren(boolean twinSide, String parentName, String childName, String parentId) {
		CcpJsonRepresentation group = getGroup(twinSide, parentName, childName, parentId);
		List<String> children = group.getAsStringList(JnEntityGrouper.Fields.child);
		return children;
	}

	/**
	 * The children of several groups of the same kind, read by id on the main side of the grouper in a single round trip
	 * (the common read, {@link JnBusinessGetGroup}, reads one group at a time).
	 * @param parentName the kind of group
	 * @param childName the name of the entity of the children
	 * @param parentIds the parent ids
	 * @return the ids of the children of each group found, by parent id; a group that does not exist is left out
	 */
	public static Map<String, List<String>> getChildrenOfGroups(String parentName, String childName, Collection<String> parentIds) {
		List<CcpJsonRepresentation> groupKeys = new ArrayList<>();
		for (String parentId : parentIds) {
			CcpJsonRepresentation groupKey = getGroupKey(parentName, childName, parentId);
			groupKeys.add(groupKey);
		}
		CcpEntityMetaData grouperDetails = JnEntityGrouper.ENTITY.getEntityMetaData();
		CcpJsonRepresentation groupsById = grouperDetails.getMultipleByIds(groupKeys);

		Map<String, List<String>> childrenByParentId = new LinkedHashMap<>();
		for (CcpJsonRepresentation groupKey : groupKeys) {
			String groupId = JnEntityGrouper.ENTITY.calculateId(groupKey);
			CcpFieldName groupIdFieldName = new CcpFieldName(groupId);
			CcpJsonRepresentation group = groupsById.getInnerJson(groupIdFieldName);
			boolean groupNotFound = group.isEmpty();

			if(groupNotFound) {
				continue;
			}

			String parentId = groupKey.getAsString(JnEntityGrouper.Fields.parentId);
			List<String> children = group.getAsStringList(JnEntityGrouper.Fields.child);
			childrenByParentId.put(parentId, children);
		}
		return childrenByParentId;
	}

	/**
	 * The children of groups of any kinds (each key with its own parent name and child name), read by id on the main side
	 * of the grouper in a single round trip.
	 * @param groupKeys the keys of the groups (see {@link #getGroupKey})
	 * @return the children of each group, in the order of the keys; empty for a group that does not exist
	 */
	public static List<List<String>> getChildrenOfEachGroup(List<CcpJsonRepresentation> groupKeys) {
		CcpEntityMetaData grouperDetails = JnEntityGrouper.ENTITY.getEntityMetaData();
		CcpJsonRepresentation groupsById = grouperDetails.getMultipleByIds(groupKeys);
		List<List<String>> childrenOfEachGroup = new ArrayList<>();
		for (CcpJsonRepresentation groupKey : groupKeys) {
			String groupId = JnEntityGrouper.ENTITY.calculateId(groupKey);
			CcpFieldName groupIdFieldName = new CcpFieldName(groupId);
			CcpJsonRepresentation group = groupsById.getInnerJson(groupIdFieldName);
			List<String> children = group.getAsStringList(JnEntityGrouper.Fields.child);
			childrenOfEachGroup.add(children);
		}
		return childrenOfEachGroup;
	}

	/**
	 * The bulk items that create, on the main side of the grouper, whole groups whose children are already known (a seed
	 * written by bulk, which the decorator of {@code @CcpEntityGrouperChild} does not see). One item per group, since a
	 * bulk keeps a single item per document: adding the children one by one in the same bulk would keep only the last.
	 * A group that already exists is replaced.
	 * @param parentName the kind of group
	 * @param childName the name of the entity of the children
	 * @param parentJsonByParentId the values each parent id came from
	 * @param childrenByParentId the ids of the children of each parent
	 * @return one bulk item per group
	 */
	public static List<CcpBulkItem> getItemsToCreateGroups(String parentName, String childName, Map<String, CcpJsonRepresentation> parentJsonByParentId, Map<String, List<String>> childrenByParentId) {
		CcpEntity grouper = getGrouper(false);
		List<CcpBulkItem> items = new ArrayList<>();
		Set<String> parentIds = childrenByParentId.keySet();
		for (String parentId : parentIds) {
			CcpJsonRepresentation groupKey = getGroupKey(parentName, childName, parentId);
			CcpJsonRepresentation parentJson = parentJsonByParentId.get(parentId);
			List<String> children = childrenByParentId.get(parentId);
			int childCount = children.size();
			CcpJsonRepresentation groupWithParentJson = groupKey.put(JnEntityGrouper.Fields.parentJson, parentJson);
			CcpJsonRepresentation groupWithChildren = groupWithParentJson.put(JnEntityGrouper.Fields.child, children);
			CcpJsonRepresentation group = groupWithChildren.put(JnEntityGrouper.Fields.childCount, childCount);
			String groupId = grouper.calculateId(groupKey);
			CcpBulkItem item = new CcpBulkItem(group, CcpBulkEntityOperationType.create, grouper, groupId);
			items.add(item);
		}
		return items;
	}

	/**
	 * The bulk items that create, on the main side of the grouper, whole groups of counters already known (written by bulk,
	 * which the decorator of {@code @CcpEntityGrouperChildCounter} does not see). The text of the counters is the one the
	 * script {@code addToCounters} writes, the keys as they are: a JSON handler may escape some characters ({@code &}), and
	 * the script, which reads the text and not the JSON, would take the escaped key for another one. A group that already
	 * exists is replaced.
	 * @param parentName the kind of group
	 * @param childName the name of the entity of the counted records
	 * @param parentJsonByParentId the values each parent id came from
	 * @param countersByParentId the counter of each key of each parent; a key holds no quote
	 * @return one bulk item per group
	 */
	public static List<CcpBulkItem> getItemsToCreateCounters(String parentName, String childName, Map<String, CcpJsonRepresentation> parentJsonByParentId, Map<String, ? extends Map<String, Integer>> countersByParentId) {
		CcpEntity grouper = getGrouper(false);
		List<CcpBulkItem> items = new ArrayList<>();
		Set<String> parentIds = countersByParentId.keySet();
		String counterPattern = CountersText.COUNTER.getValue();
		String separator = CountersText.SEPARATOR.getValue();
		String start = CountersText.START.getValue();
		String end = CountersText.END.getValue();
		for (String parentId : parentIds) {
			Map<String, Integer> counters = countersByParentId.get(parentId);
			StringJoiner countersText = new StringJoiner(separator, start, end);
			Set<String> keys = counters.keySet();
			for (String key : keys) {
				Integer count = counters.get(key);
				String counterText = String.format(counterPattern, key, count);
				countersText.add(counterText);
			}
			String child = countersText.toString();
			List<String> children = List.of(child);
			int keysCount = counters.size();
			CcpJsonRepresentation parentJson = parentJsonByParentId.get(parentId);
			CcpJsonRepresentation groupKey = getGroupKey(parentName, childName, parentId);
			CcpJsonRepresentation group = groupKey
					.put(JnEntityGrouper.Fields.parentJson, parentJson)
					.put(JnEntityGrouper.Fields.child, children)
					.put(JnEntityGrouper.Fields.childCount, keysCount);
			String groupId = grouper.calculateId(groupKey);
			CcpBulkItem item = new CcpBulkItem(group, CcpBulkEntityOperationType.create, grouper, groupId);
			items.add(item);
		}
		return items;
	}

	/**
	 * Puts the child in the group of each parent; a group that does not exist yet is created with the child as its only
	 * one, and a child already there is not repeated.
	 * @param grouper the side of the grouper (main or twin)
	 * @param parentName the kind of group
	 * @param childName the name of the entity of the child
	 * @param childId the id of the child
	 * @param parents the values of each parent, by parent id
	 */
	public static void addChild(CcpEntity grouper, String parentName, String childName, String childId, Map<String, CcpJsonRepresentation> parents) {
		CcpJsonRepresentation childIdParams = CcpOtherConstants.EMPTY_JSON.put(Scripts.childId, childId);
		Set<String> parentIdsSet = parents.keySet();
		List<String> parentIds = new ArrayList<>(parentIdsSet);
		JnGroupersAddChildItem itemOfTheParent = new JnGroupersAddChildItem(grouper, parentName, childName, childId, childIdParams, parents);
		writeGroups(parentIds, itemOfTheParent);
	}

	/**
	 * Puts several children in the group of each parent at once, for the loads written by bulk (which the decorator of
	 * {@code @CcpEntityGrouperChild} does not see): one atomic script per group, so the groups already there keep their
	 * children and nothing is read before writing. A group that does not exist yet is created with its children, and a
	 * child already there is not repeated.
	 * @param grouper the side of the grouper (main or twin)
	 * @param parentName the kind of group
	 * @param childName the name of the entity of the children
	 * @param childrenByParentId the ids of the children of each parent, with no repetition
	 * @param parents the values of each parent, by parent id
	 */
	public static void addChildren(CcpEntity grouper, String parentName, String childName, Map<String, List<String>> childrenByParentId, Map<String, CcpJsonRepresentation> parents) {
		Set<String> parentIdsSet = childrenByParentId.keySet();
		List<String> parentIds = new ArrayList<>(parentIdsSet);
		JnGroupersAddChildrenItem itemOfTheParent = new JnGroupersAddChildrenItem(grouper, parentName, childName, childrenByParentId, parents);
		writeGroups(parentIds, itemOfTheParent);
	}

	/**
	 * The bulk items that put several children in the group of each parent, to be written with the other items of the
	 * caller (see {@link #addChildren}): one atomic script per group, a child already there is not repeated and a group
	 * that does not exist yet is created with its children.
	 * @param grouper the side of the grouper (main or twin)
	 * @param parentName the kind of group
	 * @param childName the name of the entity of the children
	 * @param childrenByParentId the children of each parent, with no repetition
	 * @param parents the values of each parent, by parent id
	 * @return one bulk item per parent
	 */
	public static List<CcpBulkItem> getItemsToAddChildren(CcpEntity grouper, String parentName, String childName, Map<String, List<String>> childrenByParentId, Map<String, CcpJsonRepresentation> parents) {
		JnGroupersAddChildrenItem itemOfTheParent = new JnGroupersAddChildrenItem(grouper, parentName, childName, childrenByParentId, parents);
		List<CcpBulkItem> items = new ArrayList<>();
		Set<String> parentIds = childrenByParentId.keySet();
		for (String parentId : parentIds) {
			CcpBulkItem item = itemOfTheParent.apply(parentId);
			items.add(item);
		}
		return items;
	}

	/**
	 * The bulk items that add the child at the end of the group of each parent, to be written with the other items of the
	 * caller: a history, so an equal child already there is kept and the new one enters too, and only the last
	 * {@code maxChildren} stay; a group that does not exist yet is created with the child as its only one.
	 * @param grouper the side of the grouper (main or twin)
	 * @param parentName the kind of group
	 * @param childName the name of the entity of the child
	 * @param child the child
	 * @param maxChildren the most children the group keeps
	 * @param parents the values of each parent, by parent id
	 * @return one bulk item per parent
	 */
	public static List<CcpBulkItem> getItemsToAppendChildKeepingTheLast(CcpEntity grouper, String parentName, String childName, String child, int maxChildren, Map<String, CcpJsonRepresentation> parents) {
		CcpJsonRepresentation childParams = CcpOtherConstants.EMPTY_JSON.put(Scripts.childId, child);
		CcpJsonRepresentation childAndMaxParams = childParams.put(Scripts.maxChildren, maxChildren);
		JnGroupersAppendChildItem itemOfTheParent = new JnGroupersAppendChildItem(grouper, parentName, childName, child, childAndMaxParams, parents);
		List<CcpBulkItem> items = new ArrayList<>();
		Set<String> parentIds = parents.keySet();
		for (String parentId : parentIds) {
			CcpBulkItem item = itemOfTheParent.apply(parentId);
			items.add(item);
		}
		return items;
	}

	/**
	 * Puts the child in the group of each parent in place of the earlier version of the same record (the children that
	 * contain every text of {@code childKeys}); a group that does not exist yet is created with the child as its only one.
	 * @param grouper the side of the grouper (main or twin)
	 * @param parentName the kind of group
	 * @param childName the name of the entity of the child
	 * @param childKeys the texts that only the children of the same record contain
	 * @param child the child
	 * @param parents the values of each parent, by parent id
	 */
	public static void replaceChild(CcpEntity grouper, String parentName, String childName, List<String> childKeys, String child, Map<String, CcpJsonRepresentation> parents) {
		CcpJsonRepresentation childParams = CcpOtherConstants.EMPTY_JSON.put(Scripts.childId, child);
		CcpJsonRepresentation childAndKeysParams = childParams.put(Scripts.childKeys, childKeys);
		Set<String> parentIdsSet = parents.keySet();
		List<String> parentIds = new ArrayList<>(parentIdsSet);
		JnGroupersReplaceChildItem itemOfTheParent = new JnGroupersReplaceChildItem(grouper, parentName, childName, child, childAndKeysParams, parents);
		writeGroups(parentIds, itemOfTheParent);
	}

	/**
	 * The counters of a group of counters ({@code @CcpEntityGrouperChildCounter}), read by id on the main side of the
	 * grouper: its only child, a JSON text, parsed.
	 * @param parentName the kind of group
	 * @param childName the name of the entity of the counted records
	 * @param parentId the parent id
	 * @return the counter of each key, empty when the group does not exist
	 */
	public static CcpJsonRepresentation getCounters(String parentName, String childName, String parentId) {
		CcpJsonRepresentation group = getGroup(false, parentName, childName, parentId);
		List<String> children = group.getAsStringList(JnEntityGrouper.Fields.child);
		boolean noCounter = children.isEmpty();

		if(noCounter) {
			return CcpOtherConstants.EMPTY_JSON;
		}

		String countersText = children.get(0);
		CcpJsonRepresentation counters = new CcpJsonRepresentation(countersText);
		return counters;
	}

	/**
	 * Adds 1 to the counter of the key in the group of counters of each parent; a group that does not exist yet is created
	 * with this counter at 1.
	 * @param grouper the side of the grouper (main or twin)
	 * @param parentName the kind of group
	 * @param childName the name of the entity of the counted record
	 * @param counterKey the key of the counter
	 * @param parents the values of each parent, by parent id
	 */
	public static void incrementCounter(CcpEntity grouper, String parentName, String childName, String counterKey, Map<String, CcpJsonRepresentation> parents) {
		CcpJsonRepresentation counterKeyParams = CcpOtherConstants.EMPTY_JSON.put(Scripts.counterKey, counterKey);
		Set<String> parentIdsSet = parents.keySet();
		List<String> parentIds = new ArrayList<>(parentIdsSet);
		JnGroupersIncrementCounterItem itemOfTheParent = new JnGroupersIncrementCounterItem(grouper, parentName, childName, counterKeyParams, parents);
		writeGroups(parentIds, itemOfTheParent);
	}

	/**
	 * Adds to the counters of the group of counters of each parent its own deltas (positive or negative); a key whose
	 * counter reaches 0 leaves the group, a group left with no key is deleted, and a group that does not exist yet is
	 * created only when some key ends above 0.
	 * @param grouper the side of the grouper (main or twin)
	 * @param parentName the kind of group
	 * @param childName the name of the entity of the counted records
	 * @param deltasByParentId the amount added to the counter of each key, by parent id
	 * @param parents the values of each parent, by parent id
	 */
	public static void addToCounters(CcpEntity grouper, String parentName, String childName, Map<String, CcpJsonRepresentation> deltasByParentId, Map<String, CcpJsonRepresentation> parents) {
		Set<String> parentIdsSet = deltasByParentId.keySet();
		List<String> parentIds = new ArrayList<>(parentIdsSet);
		JnGroupersAddToCountersItem itemOfTheParent = new JnGroupersAddToCountersItem(grouper, parentName, childName, deltasByParentId, parents);
		writeGroups(parentIds, itemOfTheParent);
	}

	/**
	 * Adds 1, in the group of counters of each parent, to the counter of {@code preferredKey}, which first takes over the
	 * counters of {@code otherKeys} (the keys of the same record, which leave the group): the greatest of them plus 1,
	 * atomically. Nothing is counted when any of the keys is in the inactive part. A group that does not exist yet is
	 * created with the counter of {@code preferredKey} at 1.
	 * @param grouper the side of the grouper (main or twin)
	 * @param parentName the kind of group
	 * @param childName the name of the entity of the counted record
	 * @param preferredKey the key counted
	 * @param otherKeys the keys of the same record, taken over by {@code preferredKey}
	 * @param parents the values of each parent, by parent id
	 */
	public static void incrementPreferredCounter(CcpEntity grouper, String parentName, String childName, String preferredKey, List<String> otherKeys, Map<String, CcpJsonRepresentation> parents) {
		CcpJsonRepresentation keyGroup = getKeyGroup(preferredKey, otherKeys);
		List<CcpJsonRepresentation> keyGroups = Arrays.asList(keyGroup);
		incrementPreferredCounters(grouper, parentName, childName, keyGroups, parents);
	}

	/**
	 * As {@link #incrementPreferredCounter}, for several items at once, in a single script per group: each item of
	 * {@code keyGroups} (made by {@link #getKeyGroup}) adds 1 to its preferred key, which takes over the counters of its
	 * other keys. Nothing is written when there is no item.
	 * @param grouper the side of the grouper (main or twin)
	 * @param parentName the kind of group
	 * @param childName the name of the entity of the counted record
	 * @param keyGroups the items, each one a preferred key and its other keys
	 * @param parents the values of each parent, by parent id
	 */
	public static void incrementPreferredCounters(CcpEntity grouper, String parentName, String childName, List<CcpJsonRepresentation> keyGroups, Map<String, CcpJsonRepresentation> parents) {
		boolean noItem = keyGroups.isEmpty();

		if(noItem) {
			return;
		}

		CcpJsonRepresentation params = CcpOtherConstants.EMPTY_JSON.put(Scripts.keyGroups, keyGroups);
		Set<String> parentIdsSet = parents.keySet();
		List<String> parentIds = new ArrayList<>(parentIdsSet);
		JnGroupersCountersItem itemOfTheParent = new JnGroupersCountersItem(grouper, parentName, childName, Scripts.incrementPreferredCounter, params, parents);
		writeGroups(parentIds, itemOfTheParent);
	}

	/**
	 * An item of {@link #incrementPreferredCounters}.
	 * @param preferredKey the key counted
	 * @param otherKeys the keys of the same record, taken over by {@code preferredKey}
	 * @return the item
	 */
	public static CcpJsonRepresentation getKeyGroup(String preferredKey, List<String> otherKeys) {
		CcpJsonRepresentation keyGroup = CcpOtherConstants.EMPTY_JSON
				.put(Scripts.preferredKey, preferredKey)
				.put(Scripts.otherKeys, otherKeys);
		return keyGroup;
	}

	/**
	 * Replaces, in the group of counters of each parent, the keys of {@code fromKeys} by the keys of {@code toKeys}, each
	 * one with the greatest counter among its own and the ones replaced (the keys count the same records). With
	 * {@code keepZero}, the keys of {@code toKeys} enter even at 0 and a group that does not exist is created; without it,
	 * a group with none of {@code fromKeys} is left as it is.
	 * @param grouper the side of the grouper (main or twin)
	 * @param parentName the kind of group
	 * @param childName the name of the entity of the counted records
	 * @param fromKeys the keys that leave
	 * @param toKeys the keys that take their place
	 * @param keepZero whether the keys of {@code toKeys} enter at 0 and the group is created
	 * @param parents the values of each parent, by parent id
	 */
	public static void replaceCounterKeys(CcpEntity grouper, String parentName, String childName, List<String> fromKeys, List<String> toKeys, boolean keepZero, Map<String, CcpJsonRepresentation> parents) {
		CcpJsonRepresentation params = CcpOtherConstants.EMPTY_JSON
				.put(Scripts.fromKeys, fromKeys)
				.put(Scripts.toKeys, toKeys)
				.put(Scripts.keepZero, keepZero);
		Set<String> parentIdsSet = parents.keySet();
		List<String> parentIds = new ArrayList<>(parentIdsSet);
		JnGroupersCountersItem itemOfTheParent = new JnGroupersCountersItem(grouper, parentName, childName, Scripts.replaceCounterKeys, params, parents);
		writeGroups(parentIds, itemOfTheParent);
	}

	/**
	 * Takes the child out of the group of each parent; a group left with no child is deleted, and a group that does not
	 * exist is not created.
	 * @param grouper the side of the grouper (main or twin)
	 * @param parentName the kind of group
	 * @param childName the name of the entity of the child
	 * @param childId the id of the child
	 * @param parentIds the parent ids
	 */
	public static void removeChild(CcpEntity grouper, String parentName, String childName, String childId, List<String> parentIds) {
		CcpJsonRepresentation params = CcpOtherConstants.EMPTY_JSON.put(Scripts.childId, childId);
		JnGroupersRemoveChildItem itemOfTheParent = new JnGroupersRemoveChildItem(grouper, parentName, childName, Scripts.removeChild, params);
		writeGroups(parentIds, itemOfTheParent);
	}

	/**
	 * Takes, out of the group of each parent, its own children, {@link #BULK_SIZE} groups at a time; a group left with no
	 * child is deleted, and a group that does not exist is not created. The children leave by an atomic script, so a child
	 * that entered the group after it was read stays.
	 * @param grouper the side of the grouper (main or twin)
	 * @param parentName the kind of group
	 * @param childName the name of the entity of the children
	 * @param childrenByParentId the children that leave each group, by parent id
	 */
	public static void removeChildren(CcpEntity grouper, String parentName, String childName, Map<String, List<String>> childrenByParentId) {
		Set<String> parentIdsSet = childrenByParentId.keySet();
		List<String> parentIds = new ArrayList<>(parentIdsSet);
		JnGroupersRemoveChildrenItem itemOfTheParent = new JnGroupersRemoveChildrenItem(grouper, parentName, childName, childrenByParentId);
		writeGroups(parentIds, itemOfTheParent);
	}

	/**
	 * Takes out of the group of each parent the children kept as JSON texts that contain every text of
	 * {@code childKeys} (the versions of the same record); a group left with no child is deleted, and a group that does
	 * not exist is not created.
	 * @param grouper the side of the grouper (main or twin)
	 * @param parentName the kind of group
	 * @param childName the name of the entity of the child
	 * @param childKeys the texts that only the children of the same record contain
	 * @param parentIds the parent ids
	 */
	public static void removeChildByKeys(CcpEntity grouper, String parentName, String childName, List<String> childKeys, List<String> parentIds) {
		CcpJsonRepresentation params = CcpOtherConstants.EMPTY_JSON.put(Scripts.childKeys, childKeys);
		JnGroupersRemoveChildItem itemOfTheParent = new JnGroupersRemoveChildItem(grouper, parentName, childName, Scripts.removeChildByKeys, params);
		writeGroups(parentIds, itemOfTheParent);
	}

	/**
	 * Takes the keys out of the active part of the group of counters of each parent to its inactive part, with their
	 * counters: they stop counting ({@link #incrementPreferredCounters} skips them) and are not read. When none of them ends
	 * in the inactive part, {@code tombstoneKey} enters it at 0. A group that does not exist is created.
	 * @param grouper the side of the grouper (main or twin)
	 * @param parentName the kind of group
	 * @param childName the name of the entity of the counted records
	 * @param keys the keys of the record that stops counting
	 * @param tombstoneKey the key kept at 0 when the record never counted
	 * @param parents the values of each parent, by parent id
	 */
	public static void deactivateCounterKeys(CcpEntity grouper, String parentName, String childName, List<String> keys, String tombstoneKey, Map<String, CcpJsonRepresentation> parents) {
		CcpJsonRepresentation params = CcpOtherConstants.EMPTY_JSON
				.put(Scripts.keys, keys)
				.put(Scripts.tombstoneKey, tombstoneKey);
		writeTheCounters(grouper, parentName, childName, Scripts.deactivateCounterKeys, params, parents);
	}

	/**
	 * Brings the keys back from the inactive part of the group of counters of each parent to the active part, with their
	 * counters: they count again. A group with none of them inactive is left as it is.
	 * @param grouper the side of the grouper (main or twin)
	 * @param parentName the kind of group
	 * @param childName the name of the entity of the counted records
	 * @param keys the keys of the record that counts again
	 * @param parents the values of each parent, by parent id
	 */
	public static void reactivateCounterKeys(CcpEntity grouper, String parentName, String childName, List<String> keys, Map<String, CcpJsonRepresentation> parents) {
		CcpJsonRepresentation params = CcpOtherConstants.EMPTY_JSON.put(Scripts.keys, keys);
		writeTheCounters(grouper, parentName, childName, Scripts.reactivateCounterKeys, params, parents);
	}

	/**
	 * Takes the keys out of both parts of the group of counters of each parent. A group with none of them is left as it is.
	 * @param grouper the side of the grouper (main or twin)
	 * @param parentName the kind of group
	 * @param childName the name of the entity of the counted records
	 * @param keys the keys of the record that goes away
	 * @param parents the values of each parent, by parent id
	 */
	public static void removeCounterKeys(CcpEntity grouper, String parentName, String childName, List<String> keys, Map<String, CcpJsonRepresentation> parents) {
		CcpJsonRepresentation params = CcpOtherConstants.EMPTY_JSON.put(Scripts.keys, keys);
		writeTheCounters(grouper, parentName, childName, Scripts.removeCounterKeys, params, parents);
	}

	/**
	 * Runs a script of the groups of counters with two parts over the group of each parent.
	 * @param grouper the side of the grouper (main or twin)
	 * @param parentName the kind of group
	 * @param childName the name of the entity of the counted records
	 * @param script the script
	 * @param params the parameters of the script without the parent values
	 * @param parents the values of each parent, by parent id
	 */
	private static void writeTheCounters(CcpEntity grouper, String parentName, String childName, Scripts script, CcpJsonRepresentation params, Map<String, CcpJsonRepresentation> parents) {
		Set<String> parentIdsSet = parents.keySet();
		List<String> parentIds = new ArrayList<>(parentIdsSet);
		JnGroupersCountersItem itemOfTheParent = new JnGroupersCountersItem(grouper, parentName, childName, script, params, parents);
		writeGroups(parentIds, itemOfTheParent);
	}

	/**
	 * A scripted update of a group.
	 * @param grouper the side of the grouper (main or twin)
	 * @param groupKey the key of the group
	 * @param script the script
	 * @param params the parameters of the script
	 * @param upsert the group created as is when it does not exist (empty for none)
	 * @param scriptedUpsert whether the script also runs when the group does not exist
	 * @return the bulk item
	 */
	static CcpBulkItem getScriptedItem(CcpEntity grouper, CcpJsonRepresentation groupKey, Scripts script, CcpJsonRepresentation params, CcpJsonRepresentation upsert, boolean scriptedUpsert) {
		String source = script.getValue();
		String groupId = grouper.calculateId(groupKey);
		CcpJsonRepresentation itemWithScript = CcpOtherConstants.EMPTY_JSON.put(CcpBulkScriptedUpdateFields.script, source);
		CcpJsonRepresentation itemWithParams = itemWithScript.put(CcpBulkScriptedUpdateFields.params, params);
		CcpJsonRepresentation itemWithUpsert = itemWithParams.put(CcpBulkScriptedUpdateFields.upsert, upsert);
		CcpJsonRepresentation item = itemWithUpsert.put(CcpBulkScriptedUpdateFields.scriptedUpsert, scriptedUpsert);
		CcpBulkItem bulkItem = new CcpBulkItem(item, CcpBulkEntityOperationType.scriptedUpdate, grouper, groupId);
		return bulkItem;
	}

	/**
	 * Writes, {@link #BULK_SIZE} at a time, the scripted update of each parent.
	 * @param parentIds the parent ids
	 * @param itemOfTheParent builds the scripted update of the parent
	 */
	private static void writeGroups(List<String> parentIds, Function<String, CcpBulkItem> itemOfTheParent) {
		int parentsCount = parentIds.size();
		for (int start = 0; start < parentsCount; start += BULK_SIZE) {
			int end = Math.min(start + BULK_SIZE, parentsCount);
			List<String> page = parentIds.subList(start, end);
			List<CcpBulkItem> bulkItems = new ArrayList<>();
			for (String parentId : page) {
				CcpBulkItem item = itemOfTheParent.apply(parentId);
				bulkItems.add(item);
			}
			JnExecuteBulkOperation.INSTANCE.executeBulk(bulkItems, JnDeleteKeysFromCache.INSTANCE);
		}
	}
}
