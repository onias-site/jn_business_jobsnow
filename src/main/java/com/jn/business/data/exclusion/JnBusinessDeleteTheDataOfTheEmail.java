package com.jn.business.data.exclusion;

import com.ccp.business.CcpBusiness;
import com.ccp.constants.CcpOtherConstants;
import com.ccp.decorators.CcpJsonFieldName;
import com.ccp.decorators.CcpJsonRepresentation;
import com.ccp.especifications.db.crud.CcpGetEntityId;
import com.ccp.especifications.db.crud.CcpSelectProcedure;
import com.ccp.especifications.db.utils.entity.CcpEntity;
import com.ccp.especifications.db.utils.entity.CcpBusinessDeleteFoundRecordFromEntityAnyWhere;
import com.ccp.especifications.db.utils.entity.decorators.annotations.CcpEntityTwin;
import com.ccp.especifications.db.utils.entity.decorators.engine.CcpEntityMetaData;
import com.jn.entities.JnEntityDataExclusionRequestPending;
import com.jn.entities.fields.transformers.JnJsonTransformersFieldsEntityDefault;
import com.jn.json.fields.validation.JnJsonCommonsFields;
import com.jn.utils.JnDeleteKeysFromCache;

/**
 * The exclusion of the data of an e-mail confirmed by its owner ({@link JnEntityDataExclusionRequestPending}), in the
 * entities of one cost center whose only primary key field is {@code email}: each cost center declares a subclass with a
 * no-arg constructor naming its entities (jn runs its own after the delete of the request; the others listen to it in
 * {@code jn_write_event_subscribers}). A record is deleted wherever it is, main and twin sides ({@code deleteAnyWhere}),
 * only when it exists and once per entity, through the entity: its decorators and side effects run (the groups of {@code jn_grouper} it leaves, the purge of its history, the messages of its after delete) and
 * never for a record that is not there. One read for every presence check (FSED).
 * <p>
 * Runs in the consumer of the messaging. Input: the request as deleted ({@code email} as a hash with the readable one in
 * {@code originalEmail}), or only the readable {@code email}.
 */
public abstract class JnBusinessDeleteTheDataOfTheEmail implements CcpBusiness {

	/** The entities of the cost center whose only primary key field is {@code email}. */
	private final CcpEntity[] entities;

	/**
	 * Names the entities of the cost center.
	 * @param entities the entities whose only primary key field is {@code email}
	 */
	protected JnBusinessDeleteTheDataOfTheEmail(CcpEntity... entities) {
		this.entities = entities;
	}

	/**
	 * Deletes the e-mail from the entities (see the class description).
	 * @param json the request deleted
	 * @return the same JSON
	 */
	public CcpJsonRepresentation apply(CcpJsonRepresentation json) {
		// each entity hashes the readable e-mail on its own to find its record
		boolean emailAlreadyHashed = json.containsField(JnJsonTransformersFieldsEntityDefault.JsonFieldNames.originalEmail);
		CcpJsonFieldName readableEmailField = emailAlreadyHashed ? JnJsonTransformersFieldsEntityDefault.JsonFieldNames.originalEmail : JnJsonCommonsFields.email;
		String readableEmail = json.getAsString(readableEmailField);
		CcpJsonRepresentation emailToDelete = CcpOtherConstants.EMPTY_JSON.put(JnJsonCommonsFields.email, readableEmail);

		CcpGetEntityId getEntityId = new CcpGetEntityId(emailToDelete);
		CcpSelectProcedure procedure = getEntityId.toBeginProcedureAnd();
		for (CcpEntity entity : this.entities) {
			procedure = withTheDeletionOf(procedure, entity, emailToDelete);
		}

		procedure
			.executeAction(CcpOtherConstants.DO_NOTHING)
			.andFinallyReturningTheseFields(JsonFieldNames.inexistentField)
		.endThisProcedure(this, CcpOtherConstants.DO_NOTHING, CcpOtherConstants.DO_NOTHING, JnDeleteKeysFromCache.INSTANCE)
		;
		return json;
	}

	/**
	 * Adds to the procedure the deletion of the record of the entity, when present in its main side or in its twin.
	 * @param procedure the procedure being declared
	 * @param entity the entity
	 * @param emailToDelete the readable e-mail, the key of the record
	 * @return the procedure with the deletion
	 */
	private static CcpSelectProcedure withTheDeletionOf(CcpSelectProcedure procedure, CcpEntity entity, CcpJsonRepresentation emailToDelete) {
		CcpBusiness deleteTheMainSide = new CcpBusinessDeleteFoundRecordFromEntityAnyWhere(entity, entity, emailToDelete);
		CcpSelectProcedure procedureWithTheMainSide = procedure
				.ifThisIdIsPresentInEntity(entity).executeAction(deleteTheMainSide).and();

		CcpEntityMetaData entityMetaData = entity.getEntityMetaData();
		Class<?> configurationClass = entityMetaData.configurationClass;
		boolean hasNoTwin = false == configurationClass.isAnnotationPresent(CcpEntityTwin.class);

		if(hasNoTwin) {
			return procedureWithTheMainSide;
		}

		CcpEntity twinEntity = entity.getTwinEntity();
		CcpBusiness deleteTheTwinSide = new CcpBusinessDeleteFoundRecordFromEntityAnyWhere(entity, twinEntity, emailToDelete);
		CcpSelectProcedure procedureWithBothSides = procedureWithTheMainSide
				.ifThisIdIsPresentInEntity(twinEntity).executeAction(deleteTheTwinSide).and();
		return procedureWithBothSides;
	}

	/** Fields of the procedure. */
	enum JsonFieldNames implements CcpJsonFieldName{
		/** The {@code inexistentField} field: the procedure returns no field. */
		inexistentField
	}
}
