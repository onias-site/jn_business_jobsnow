package com.jn.entities.decorators.engine;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.Function;

import com.ccp.decorators.CcpJsonRepresentation;
import com.ccp.especifications.db.utils.entity.CcpEntity;
import com.ccp.especifications.db.utils.entity.decorators.annotations.CcpEntityGrouperChildCounter;
import com.jn.utils.JnGroupers;

/**
 * Decorator of {@code @CcpEntityGrouperChildCounter} (given as its {@code beforeDecoratorClass}) that counts the record
 * as {@link JnGrouperChildCounterOnBothSidesEntityBeforeWrite} does (once, its previous write found on either side of a
 * twin entity), but under a key that the group chooses: the {@code counterKeyClass} produces a {@code List<String>}
 * whose first item is the preferred key and the others the keys it stands for. The preferred key gets 1 more when it is
 * already a key of the group (even at 0), otherwise each of the others does ({@link JnGroupers#incrementPreferredCounter}).
 * Whoever puts the preferred key in the group or takes it out ({@link JnGroupers#replaceCounterKeys}) decides which keys
 * count, and the database runs both scripts one after the other, so a record counted at the moment of the replacement
 * is never lost nor counted under a key that already left. Made for the totals of views of the resumes, where the
 * LinkedIn address stands for the resumes that use it once its viewing is allowed.
 */
public class JnGrouperChildPreferredCounterOnBothSidesEntityBeforeWrite extends JnGrouperChildCounterOnBothSidesEntityBeforeWrite {

	/**
	 * Wraps the entity.
	 * @param entity the entity decorated so far
	 * @param annotation the counting configured for the entity
	 */
	public JnGrouperChildPreferredCounterOnBothSidesEntityBeforeWrite(CcpEntity entity, CcpEntityGrouperChildCounter annotation) {
		super(entity, annotation);
	}

	/**
	 * Counts the record under the preferred key or under the keys it stands for, as the group decides.
	 * @param grouper the main side of the grouper
	 * @param parentName the kind of group
	 * @param childName the name of the entity of the counted record
	 * @param json the record, its fields not transformed yet
	 * @param newParents the values of each parent the record entered, by parent id
	 */
	protected void countTheRecord(CcpEntity grouper, String parentName, String childName, CcpJsonRepresentation json, Map<String, CcpJsonRepresentation> newParents) {
		Function<CcpJsonRepresentation, List<String>> counterKeysProducer = this.getCounterKeyProducer();
		List<String> counterKeys = counterKeysProducer.apply(json);
		boolean noKey = counterKeys.isEmpty();

		if(noKey) {
			return;
		}

		String preferredKey = counterKeys.get(0);
		int keysCount = counterKeys.size();
		List<String> keysAfterThePreferred = counterKeys.subList(1, keysCount);
		List<String> otherKeys = new ArrayList<>(keysAfterThePreferred);
		JnGroupers.incrementPreferredCounter(grouper, parentName, childName, preferredKey, otherKeys, newParents);
	}
}
