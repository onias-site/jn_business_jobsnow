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
 * twin entity), but under the key that the {@code counterKeyClass} chooses: it produces a {@code List<String>} whose
 * first item is the key counted and the others the keys of the same record, whose counters the first one takes over
 * ({@link JnGroupers#incrementPreferredCounter}): the first key gets the greatest of them plus 1 and the others leave
 * the group. Since 2026-12-10 the producer, not the group, chooses, so a group created at the turn of its period counts
 * under the right key at once. Made for the totals of views of the resumes, where the LinkedIn address stands for the
 * resume that uses it while its viewing is allowed.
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
	 * Counts the record under the key chosen by the producer, which takes over the counters of the other keys.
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
