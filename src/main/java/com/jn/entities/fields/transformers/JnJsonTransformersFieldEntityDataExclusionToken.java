package com.jn.entities.fields.transformers;

import com.jn.entities.JnEntityDataExclusionRequestPending;
import com.jn.entities.fields.transformers.JnJsonTransformersFieldsEntityDefault.JsonFieldNames;
import com.jn.json.fields.validation.JnJsonCommonsFields;

/**
 * Transforms the {@code token} of the request for the exclusion of data ({@link JnEntityDataExclusionRequestPending}) into
 * its SHA-1 hash, keeping the readable one in {@code originalToken}: the hash can be part of the primary key, the readable
 * one goes in the e-mail.
 */
public class JnJsonTransformersFieldEntityDataExclusionToken extends JnJsonTransformersFieldEntityFieldCalculateHash {
	/** Configures the transformer for the token of the request. */
	public JnJsonTransformersFieldEntityDataExclusionToken() {
		super(JnJsonCommonsFields.originalToken, JnEntityDataExclusionRequestPending.Fields.token, JsonFieldNames.tokenHash);
	}
}
