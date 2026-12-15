package com.jn.business.data.exclusion;

import com.ccp.business.CcpBusiness;
import com.ccp.constants.CcpOtherConstants;
import com.ccp.decorators.CcpJsonRepresentation;
import com.ccp.decorators.CcpTimeDecorator;
import com.ccp.especifications.email.CcpEmailSuppressionList;
import com.jn.entities.JnEntityDataExclusionRequestPending;
import com.jn.entities.JnEntityEmailSuppressed;
import com.jn.entities.fields.transformers.JnJsonTransformersFieldsEntityDefault;

/**
 * After the delete of {@link JnEntityDataExclusionRequestPending}, before any other deletion: writes the e-mail in
 * {@link JnEntityEmailSuppressed} with the list {@code data_exclusion}, so nothing is sent to it anymore. It runs first
 * because the insert of a suppression is announced to vis, which inactivates the recruiter: the deletions that come after it
 * find the recruiter in the twin and delete it from there too.
 * <p>Input: the request as deleted ({@code email} as a hash with the readable one in {@code originalEmail}).
 */
public class JnBusinessSuppressTheEmailOfTheDataExclusion implements CcpBusiness {
	/** The single instance: the class keeps no state. */
	public final static JnBusinessSuppressTheEmailOfTheDataExclusion INSTANCE = new JnBusinessSuppressTheEmailOfTheDataExclusion();

	private JnBusinessSuppressTheEmailOfTheDataExclusion() {}

	/**
	 * Suppresses the e-mail (see the class description).
	 * @param json the request deleted
	 * @return the same JSON
	 */
	public CcpJsonRepresentation apply(CcpJsonRepresentation json) {
		String readableEmail = json.getAsString(JnJsonTransformersFieldsEntityDefault.JsonFieldNames.originalEmail);
		CcpTimeDecorator now = new CcpTimeDecorator();
		long createdInSeconds = now.content / 1000;
		String listName = CcpEmailSuppressionList.data_exclusion.name();
		CcpJsonRepresentation suppression = CcpOtherConstants.EMPTY_JSON
				.put(JnEntityEmailSuppressed.Fields.email, readableEmail)
				.put(JnEntityEmailSuppressed.Fields.created, createdInSeconds)
				.put(JnEntityEmailSuppressed.Fields.suppressionList, listName);
		JnEntityEmailSuppressed.ENTITY.save(suppression);
		return json;
	}
}
