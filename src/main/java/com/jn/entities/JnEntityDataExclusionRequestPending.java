package com.jn.entities;

import java.util.ArrayList;
import java.util.List;

import com.ccp.constants.CcpOtherConstants;
import com.ccp.decorators.CcpJsonFieldName;
import com.ccp.decorators.CcpJsonRepresentation;
import com.ccp.especifications.db.bulk.CcpBulkItem;
import com.ccp.especifications.db.utils.entity.CcpEntity;
import com.ccp.especifications.db.utils.entity.decorators.annotations.CcpEntityAsyncWriter;
import com.ccp.especifications.db.utils.entity.decorators.annotations.CcpEntityCache;
import com.ccp.especifications.db.utils.entity.decorators.annotations.CcpEntityDisposable;
import com.ccp.especifications.db.utils.entity.decorators.annotations.CcpEntityFieldsTransformer;
import com.ccp.especifications.db.utils.entity.decorators.annotations.CcpEntityFieldsValidator;
import com.ccp.especifications.db.utils.entity.decorators.annotations.CcpEntityTwin;
import com.ccp.especifications.db.utils.entity.decorators.annotations.messages.write.CcpAfterSaveFromMainEntitySendAnEmailMessageAndIfFailsThrowAnError;
import com.ccp.especifications.db.utils.entity.decorators.annotations.operations.CcpAfterDeleteFromMainEntity;
import com.ccp.especifications.db.utils.entity.decorators.annotations.operations.CcpBeforeSaveFromMainEntity;
import com.ccp.especifications.db.utils.entity.decorators.engine.CcpEntityFactory;
import com.ccp.especifications.db.utils.entity.decorators.enums.CcpEntityExpurgableOptions;
import com.ccp.especifications.db.utils.entity.decorators.interfaces.CcpEntityConfigurator;
import com.ccp.especifications.db.utils.entity.fields.annotations.CcpEntityFieldPrimaryKey;
import com.ccp.especifications.db.utils.entity.fields.annotations.CcpEntityFieldTransformer;
import com.ccp.especifications.db.utils.entity.fields.annotations.CcpEntityFieldWrittenBeforeTheSave;
import com.ccp.json.validations.fields.annotations.CcpJsonCopyFieldValidationsFrom;
import com.ccp.json.validations.fields.annotations.CcpJsonFieldValidatorRequired;
import com.jn.business.data.exclusion.JnBusinessDeleteTheDataOfTheEmailFromJn;
import com.jn.business.data.exclusion.JnBusinessGenerateTheDataExclusionToken;
import com.jn.business.data.exclusion.JnBusinessPublishDataExclusionConfirmed;
import com.jn.business.data.exclusion.JnBusinessRefuseTheDataExclusionRequestAlreadyMade;
import com.jn.business.data.exclusion.JnBusinessSuppressTheEmailOfTheDataExclusion;
import com.jn.business.messages.JnEmailFooter;
import com.jn.business.messages.JnNotifyUserAboutDataExclusionToken;
import com.jn.db.bulk.JnExecuteBulkOperation;
import com.jn.entities.decorators.engine.JnAsyncWriterEntity;
import com.jn.entities.decorators.engine.JnDisposableEntity;
import com.jn.entities.fields.transformers.JnJsonTransformersFieldEntityDataExclusionToken;
import com.jn.entities.fields.transformers.JnJsonTransformersFieldsEntityDefault;
import com.jn.json.fields.validation.JnJsonCommonsFields;
import com.jn.utils.JnDeleteKeysFromCache;
import com.jn.utils.JnLanguage;

/**
 * The requests for the exclusion of the data of an e-mail, made from the screen {@code /privacidade} of the front end (since
 * 2026-12-14): the {@code email} asked (the one typed by who is not logged in, or the one of the session) and the
 * {@code token} that proves it belongs to who asked. The token is born before the save
 * ({@link JnBusinessGenerateTheDataExclusionToken}), is kept as its SHA-1 hash and goes, readable, in the e-mail that the
 * save sends ({@link JnNotifyUserAboutDataExclusionToken}). A request whose id (e-mail and token) is already here or in the
 * twin is refused with 409 ({@link JnBusinessRefuseTheDataExclusionRequestAlreadyMade}): a solved request never comes back.
 * <p>
 * Typing the token in the confirmation screen deletes the request, which moves it to the twin
 * {@code jn_data_exclusion_request_solved}, and then, in this order:
 * <ol>
 * <li>deletes the e-mail, main and twin sides, from every entity of jn whose only primary key field is {@code email}
 * ({@link JnBusinessDeleteTheDataOfTheEmailFromJn}), each delete running the decorators and side effects of its entity
 * (the groups of {@code jn_grouper} it leaves, the purge of its history, the messages of its after delete);</li>
 * <li>announces the exclusion to the other cost centers through {@code jn_write_event_subscribers}
 * ({@link JnBusinessPublishDataExclusionConfirmed}), which delete it from their own entities of the same kind (in the
 * consumer the messages run in the same thread, so before the next step);</li>
 * <li>suppresses the e-mail in {@code jn_email_suppressed} ({@link JnBusinessSuppressTheEmailOfTheDataExclusion}), last, so
 * that the messages of the deletes (the e-mail of the resume deleted, for example) still reach it: from then on nothing
 * is sent to it.</li>
 * </ol>
 * <p>
 * Configuration:
 * <ul>
 * <li>index {@code jn_data_exclusion_request_pending}</li>
 * <li>records cached for 3600 seconds</li>
 * <li>written asynchronously, through messaging (it sends an e-mail)</li>
 * <li>twin entity {@code jn_data_exclusion_request_solved}</li>
 * <li>disposable: records expire by the {@code hourly} granularity</li>
 * </ul>
 */
@CcpEntityCache(3600)
@CcpEntityAsyncWriter(JnAsyncWriterEntity.class)
@CcpEntityFieldsValidator(JnEntityDataExclusionRequestPending.Fields.class)
@CcpEntityFieldsTransformer(JnJsonTransformersFieldsEntityDefault.class)
@CcpEntityDisposable(value = JnDisposableEntity.class, timeOption = CcpEntityExpurgableOptions.hourly)
@CcpBeforeSaveFromMainEntity(execute = {JnBusinessGenerateTheDataExclusionToken.class, JnBusinessRefuseTheDataExclusionRequestAlreadyMade.class}, operationHandlers = {})
@CcpAfterSaveFromMainEntitySendAnEmailMessageAndIfFailsThrowAnError(JnNotifyUserAboutDataExclusionToken.class)
@CcpAfterDeleteFromMainEntity(execute = {JnBusinessDeleteTheDataOfTheEmailFromJn.class, JnBusinessPublishDataExclusionConfirmed.class, JnBusinessSuppressTheEmailOfTheDataExclusion.class}, operationHandlers = {})
@CcpEntityTwin(
		twinEntityName = "jn_data_exclusion_request_solved",
		bulkExecutorClass = JnExecuteBulkOperation.class,
		functionToDeleteKeysInTheCacheClass = JnDeleteKeysFromCache.class
		)
public class JnEntityDataExclusionRequestPending implements CcpEntityConfigurator {
	/** The single instance: the class keeps no state. */
	public final static JnEntityDataExclusionRequestPending INSTANCE = new JnEntityDataExclusionRequestPending();

	private JnEntityDataExclusionRequestPending() {}

	/** The entity {@code jn_data_exclusion_request_pending}, with every decorator of this configuration. */
	public static final CcpEntity ENTITY = new CcpEntityFactory(JnEntityDataExclusionRequestPending.class).entityInstance;

	/** The texts of the seeds that are not placeholders. */
	enum SeedTexts implements CcpJsonFieldName {
		/** The sender of the e-mail. */
		sender { public String getValue() { return "curriculos@onias.site"; } },
		/** The address of the front end, the start of the link of the confirmation screen. */
		FRONTEND_URL { public String getValue() { return "https://onias.site"; } },
	}

	/** The placeholders of the e-mail that come from the sending parameters. */
	enum MessageFields implements CcpJsonFieldName {
		/** The address of the front end, kept in the {@code moreParameters} of the sending parameters. */
		frontendUrl,
	}

	/**
	 * Seeds the e-mail of the token, in Portuguese and English, and its sending parameters.
	 * @return the seed records
	 */
	public List<CcpBulkItem> getFirstRecordsToInsert() {
		String templateId = JnNotifyUserAboutDataExclusionToken.class.getName();
		String email = "{" + Fields.email + "}";
		String token = "{" + Fields.token + "}";
		String confirmationLink = "{" + MessageFields.frontendUrl + "}/privacidade/exclusao-de-dados?email=" + email;

		String portugueseMessage = "<html><body><p>Olá, recebemos um pedido de exclusão dos dados do e-mail " + email + " no Onias.Site.</p>"
				+ "<p>Para confirmar a exclusão, informe o token <b>" + token + "</b> na <a href='" + confirmationLink + "' target='_blank'>tela de confirmação</a>. "
				+ "O token expira em até 1 hora.</p>"
				+ "<p>Confirmada a exclusão, os dados deste e-mail são apagados e nenhum outro e-mail é enviado a ele.</p>"
				+ "<p>Se não foi você quem pediu, ignore este e-mail: nada será excluído.</p>"
				+ JnEmailFooter.portuguese.getValue() + "</body></html>";
		String englishMessage = "<html><body><p>Hello, we received a request to exclude the data of the e-mail " + email + " from Onias.Site.</p>"
				+ "<p>To confirm the exclusion, type the token <b>" + token + "</b> in the <a href='" + confirmationLink + "' target='_blank'>confirmation screen</a>. "
				+ "The token expires within 1 hour.</p>"
				+ "<p>Once the exclusion is confirmed, the data of this e-mail are deleted and no other e-mail is sent to it.</p>"
				+ "<p>If you did not ask for it, ignore this e-mail: nothing will be excluded.</p>"
				+ JnEmailFooter.english.getValue() + "</body></html>";

		CcpJsonRepresentation templateWithTemplateId = CcpOtherConstants.EMPTY_JSON
				.put(JnJsonCommonsFields.templateId, templateId);
		CcpJsonRepresentation portugueseTemplate = templateWithTemplateId
				.put(JnJsonCommonsFields.language, JnLanguage.portuguese)
				.put(JnJsonCommonsFields.subject, "Confirme a exclusão dos seus dados do Onias.Site")
				.put(JnJsonCommonsFields.message, portugueseMessage);
		CcpJsonRepresentation englishTemplate = templateWithTemplateId
				.put(JnJsonCommonsFields.language, JnLanguage.english)
				.put(JnJsonCommonsFields.subject, "Confirm the exclusion of your data from Onias.Site")
				.put(JnJsonCommonsFields.message, englishMessage);

		String sender = SeedTexts.sender.getValue();
		String frontendUrl = SeedTexts.FRONTEND_URL.getValue();
		CcpJsonRepresentation parameters = CcpOtherConstants.EMPTY_JSON
				.put(JnJsonCommonsFields.sender, sender)
				.put(JnJsonCommonsFields.subjectType, templateId)
				.put(JnJsonCommonsFields.templateId, templateId)
				.addToItem(JnJsonCommonsFields.moreParameters, MessageFields.frontendUrl, frontendUrl);

		List<CcpBulkItem> templateItems = CcpEntityConfigurator.super.toCreateBulkItems(JnEntityEmailTemplateMessage.ENTITY, portugueseTemplate, englishTemplate);
		List<CcpBulkItem> parametersItems = CcpEntityConfigurator.super.toCreateBulkItems(JnEntityEmailParametersToSend.ENTITY, parameters);

		List<CcpBulkItem> firstRecords = new ArrayList<>(templateItems);
		firstRecords.addAll(parametersItems);
		return firstRecords;
	}

	/**
	 * The fields of the entity, with their validation rules (this enum is the class named by
	 * {@code @CcpEntityFieldsValidator}).
	 */
	public static enum Fields implements CcpJsonFieldName{
		/** The {@code email} field: part of the primary key (kept as SHA-1 hash), validated as in {@code JnJsonCommonsFields}. */
		@CcpEntityFieldPrimaryKey
		@CcpJsonCopyFieldValidationsFrom(JnJsonCommonsFields.class)
		email,

		/**
		 * The {@code token} field: part of the primary key, written before the save
		 * ({@link JnBusinessGenerateTheDataExclusionToken}) and kept as its SHA-1 hash
		 * ({@link JnJsonTransformersFieldEntityDataExclusionToken}).
		 */
		@CcpEntityFieldPrimaryKey
		@CcpEntityFieldWrittenBeforeTheSave
		@CcpJsonCopyFieldValidationsFrom(JnJsonCommonsFields.class)
		@CcpEntityFieldTransformer(JnJsonTransformersFieldEntityDataExclusionToken.class)
		token,

		/** The {@code language} field: required, the language of the e-mail of the token ({@code JnLanguage}). */
		@CcpJsonFieldValidatorRequired
		@CcpJsonCopyFieldValidationsFrom(JnJsonCommonsFields.class)
		language,
	}
}
