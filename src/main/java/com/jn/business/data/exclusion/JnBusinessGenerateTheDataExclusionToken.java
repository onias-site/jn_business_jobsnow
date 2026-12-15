package com.jn.business.data.exclusion;

import com.ccp.business.CcpBusiness;
import com.ccp.decorators.CcpJsonRepresentation;
import com.jn.entities.JnEntityDataExclusionRequestPending;
import com.jn.entities.fields.transformers.JnJsonTransformersFieldsEntityDefault;

/**
 * Before the save of {@link JnEntityDataExclusionRequestPending}: the {@code token} is born here, readable, when the request
 * brings none. The asynchronous writer publishes the request as it came, so the token must exist before the check of
 * {@link JnBusinessRefuseTheDataExclusionRequestAlreadyMade} and before the field transformer, which only hashes it.
 */
public class JnBusinessGenerateTheDataExclusionToken implements CcpBusiness {
	/** The single instance: the class keeps no state. */
	public final static JnBusinessGenerateTheDataExclusionToken INSTANCE = new JnBusinessGenerateTheDataExclusionToken();

	private JnBusinessGenerateTheDataExclusionToken() {}

	/**
	 * Puts a new random token in the request, unless it has one.
	 * @param json the request
	 * @return the request with its token
	 */
	public CcpJsonRepresentation apply(CcpJsonRepresentation json) {
		String token = json.getOrDefault(JnEntityDataExclusionRequestPending.Fields.token, () -> JnJsonTransformersFieldsEntityDefault.getOriginalToken());
		CcpJsonRepresentation jsonWithToken = json.put(JnEntityDataExclusionRequestPending.Fields.token, token);
		return jsonWithToken;
	}
}
