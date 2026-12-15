package com.jn.business.data.exclusion;

import com.ccp.especifications.db.utils.entity.decorators.enums.CcpEntityDecoratorOperationType;
import com.jn.entities.JnEntityDataExclusionRequestPending;
import com.jn.mensageria.JnBusinessPublishWriteEvent;

/**
 * Announces the exclusion of the data of an e-mail, confirmed by the delete of {@link JnEntityDataExclusionRequestPending},
 * to whoever listens to it in {@code jn_write_event_subscribers}: each cost center deletes the e-mail from its own entities
 * whose only primary key field is {@code email} (a subclass of {@link JnBusinessDeleteTheDataOfTheEmail}).
 */
public class JnBusinessPublishDataExclusionConfirmed extends JnBusinessPublishWriteEvent {

	/** Names the event: the delete of {@code jn_data_exclusion_request_pending}. */
	public JnBusinessPublishDataExclusionConfirmed() {
		super(JnEntityDataExclusionRequestPending.ENTITY, CcpEntityDecoratorOperationType.delete);
	}
}
