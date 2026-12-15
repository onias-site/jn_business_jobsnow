package com.jn.business.data.exclusion;

import com.ccp.business.CcpBusiness;
import com.ccp.constants.CcpOtherConstants;
import com.ccp.decorators.CcpJsonFieldName;
import com.ccp.decorators.CcpJsonRepresentation;
import com.ccp.especifications.db.crud.CcpGetEntityId;
import com.ccp.especifications.db.utils.entity.CcpEntity;
import com.jn.entities.JnEntityDataExclusionRequestPending;
import com.jn.utils.JnDeleteKeysFromCache;

/**
 * Before the save of {@link JnEntityDataExclusionRequestPending}, after the token is born
 * ({@link JnBusinessGenerateTheDataExclusionToken}): the same request (e-mail and token) can not be inserted again, neither
 * while it is pending nor after it was solved, which would bring it back from the twin
 * {@code jn_data_exclusion_request_solved}. Both cases throw {@code CcpErrorFlowDisturb} with status 409
 * ({@link JnProcessStatusDataExclusionRequest#requestAlreadyMade}), which cancels the save. One read for both checks (FSED).
 */
public class JnBusinessRefuseTheDataExclusionRequestAlreadyMade implements CcpBusiness {
	/** The single instance: the class keeps no state. */
	public final static JnBusinessRefuseTheDataExclusionRequestAlreadyMade INSTANCE = new JnBusinessRefuseTheDataExclusionRequestAlreadyMade();

	private JnBusinessRefuseTheDataExclusionRequestAlreadyMade() {}

	/**
	 * Refuses the request already made (see the class description).
	 * @param json the request, with its token
	 * @return the same JSON
	 */
	public CcpJsonRepresentation apply(CcpJsonRepresentation json) {
		CcpEntity solvedRequests = JnEntityDataExclusionRequestPending.ENTITY.getTwinEntity();

		new CcpGetEntityId(json)
		.toBeginProcedureAnd()
			.ifThisIdIsPresentInEntity(JnEntityDataExclusionRequestPending.ENTITY).returnStatus(JnProcessStatusDataExclusionRequest.requestAlreadyMade).and()
			.ifThisIdIsPresentInEntity(solvedRequests).returnStatus(JnProcessStatusDataExclusionRequest.requestAlreadyMade).and()
			.executeAction(CcpOtherConstants.DO_NOTHING)
			.andFinallyReturningTheseFields(JsonFieldNames.inexistentField)
		.endThisProcedure(this, CcpOtherConstants.DO_NOTHING, CcpOtherConstants.DO_NOTHING, JnDeleteKeysFromCache.INSTANCE)
		;
		return json;
	}

	/** Fields of the procedure. */
	enum JsonFieldNames implements CcpJsonFieldName{
		/** The {@code inexistentField} field: the procedure returns no field. */
		inexistentField
	}
}
