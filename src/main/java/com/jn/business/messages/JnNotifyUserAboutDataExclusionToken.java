package com.jn.business.messages;

import com.ccp.decorators.CcpJsonRepresentation;
import com.jn.entities.JnEntityDataExclusionRequestPending;
import com.jn.entities.fields.transformers.JnJsonTransformersFieldsEntityDefault;
import com.jn.json.fields.validation.JnJsonCommonsFields;

/**
 * The e-mail of the token of the request for the exclusion of data ({@link JnEntityDataExclusionRequestPending}), sent by
 * its save: the token to type in the confirmation screen and the link of that screen. The record arrives with the hashes of
 * the {@code email} and of the {@code token}, so the readable ones are renamed back: the e-mail goes to the readable
 * address and shows the readable token.
 */
public class JnNotifyUserAboutDataExclusionToken implements JnMessageTemplate {
	/** The single instance: the class keeps no state. */
	public final static JnNotifyUserAboutDataExclusionToken INSTANCE = new JnNotifyUserAboutDataExclusionToken();

	private JnNotifyUserAboutDataExclusionToken() {}

	/**
	 * Renames the readable e-mail and token back to {@code email} and {@code token}.
	 * @param json the values of the message
	 * @return the values with the readable e-mail and token
	 */
	public CcpJsonRepresentation apply(CcpJsonRepresentation json) {
		CcpJsonRepresentation withOriginalEmail = json
				.renameField(JnJsonTransformersFieldsEntityDefault.JsonFieldNames.originalEmail, JnJsonCommonsFields.email);
		CcpJsonRepresentation withOriginalToken = withOriginalEmail
				.renameField(JnJsonCommonsFields.originalToken, JnJsonCommonsFields.token);
		return withOriginalToken;
	}
}
