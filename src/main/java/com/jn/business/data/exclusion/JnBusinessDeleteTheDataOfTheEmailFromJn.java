package com.jn.business.data.exclusion;

import com.jn.entities.JnEntityCommandNotAllowedToUser;
import com.jn.entities.JnEntityDataExclusionRequestPending;
import com.jn.entities.JnEntityEmailTemporarilyBlocked;
import com.jn.entities.JnEntityInstantMessengerUser;
import com.jn.entities.JnEntityLoginEmail;

/**
 * After the delete of {@link JnEntityDataExclusionRequestPending}: deletes the e-mail from every entity of jn whose only
 * primary key field is {@code email}, main and twin sides. {@code jn_email_suppressed} is left out on purpose: the
 * exclusion writes the e-mail there ({@link JnBusinessSuppressTheEmailOfTheDataExclusion}), so nothing is sent to it anymore.
 */
public class JnBusinessDeleteTheDataOfTheEmailFromJn extends JnBusinessDeleteTheDataOfTheEmail {

	/** Names the entities of jn. */
	public JnBusinessDeleteTheDataOfTheEmailFromJn() {
		super(
				JnEntityCommandNotAllowedToUser.ENTITY,
				JnEntityEmailTemporarilyBlocked.ENTITY,
				JnEntityInstantMessengerUser.ENTITY,
				JnEntityLoginEmail.ENTITY
				);
	}
}
