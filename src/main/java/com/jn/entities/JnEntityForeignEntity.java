package com.jn.entities;

import java.util.List;

import com.ccp.constants.CcpOtherConstants;
import com.ccp.decorators.CcpJsonFieldName;
import com.ccp.decorators.CcpJsonRepresentation;
import com.ccp.decorators.CcpReflectionConstructorDecorator;
import com.ccp.decorators.CcpStringDecorator;
import com.ccp.especifications.db.bulk.CcpBulkEntityOperationType;
import com.ccp.especifications.db.bulk.CcpBulkItem;
import com.ccp.especifications.db.utils.entity.CcpEntity;
import com.ccp.especifications.db.utils.entity.decorators.annotations.CcpEntityCache;
import com.ccp.especifications.db.utils.entity.decorators.annotations.CcpEntityFieldsTransformer;
import com.ccp.especifications.db.utils.entity.decorators.annotations.CcpEntityFieldsValidator;
import com.ccp.especifications.db.utils.entity.decorators.engine.CcpEntityFactory;
import com.ccp.especifications.db.utils.entity.decorators.interfaces.CcpEntityConfigurator;
import com.ccp.especifications.db.utils.entity.fields.annotations.CcpEntityFieldPrimaryKey;
import com.ccp.json.validations.fields.annotations.CcpJsonFieldValidatorRequired;
import com.ccp.json.validations.fields.annotations.type.CcpJsonFieldTypeString;
import com.jn.entities.fields.transformers.JnJsonTransformersFieldsEntityDefault;

/**
 * The configuration class of an entity of one cost center that another one needs (since 2026-12-03): the cost center
 * that owns the entity seeds the name of its configuration class, and the other one builds the entity by that name,
 * without importing the owner, the same way the APIs run the validator of the session ({@link JnEntitySessionValidator}).
 * <p>
 * Configuration:
 * <ul>
 * <li>index {@code jn_foreign_entity}</li>
 * <li>records cached for 3600 seconds</li>
 * </ul>
 */
@CcpEntityCache(3600)
@CcpEntityFieldsValidator(JnEntityForeignEntity.Fields.class)
@CcpEntityFieldsTransformer(JnJsonTransformersFieldsEntityDefault.class)
public class JnEntityForeignEntity implements CcpEntityConfigurator {
	/** The single instance: the class keeps no state. */
	public final static JnEntityForeignEntity INSTANCE = new JnEntityForeignEntity();

	private JnEntityForeignEntity() {}

	/** The entity {@code jn_foreign_entity}, with every decorator of this configuration. */
	public static final CcpEntity ENTITY = new CcpEntityFactory(JnEntityForeignEntity.class).entityInstance;

	/**
	 * The fields of the entity, with their validation rules (this enum is the class named by
	 * {@code @CcpEntityFieldsValidator}).
	 */
	public static enum Fields implements CcpJsonFieldName{
		/** The {@code foreignEntityName} field: the primary key, one of {@link JnForeignEntityNames}. */
		@CcpEntityFieldPrimaryKey
		@CcpJsonFieldTypeString(allowedValuesEnum = JnForeignEntityNames.class)
		foreignEntityName,
		/** The {@code configurationClass} field: the name of the configuration class of the entity. */
		@CcpJsonFieldValidatorRequired
		@CcpJsonFieldTypeString(minLength = 1, maxLength = 200)
		configurationClass,
		;
	}

	/**
	 * The key of the entity of the given name.
	 * @param foreignEntityName the name of the entity
	 * @return the key
	 */
	public static CcpJsonRepresentation getKey(JnForeignEntityNames foreignEntityName) {
		String foreignEntityNameValue = foreignEntityName.name();
		CcpJsonRepresentation key = CcpOtherConstants.EMPTY_JSON.put(Fields.foreignEntityName, foreignEntityNameValue);
		return key;
	}

	/**
	 * The seed of the entity of the given name, for the {@code getFirstRecordsToInsert} of an entity of the cost center
	 * that owns it.
	 * @param foreignEntityName the name of the entity
	 * @param configurationClass the configuration class of the entity
	 * @return the seed records
	 */
	public static List<CcpBulkItem> getSeeds(JnForeignEntityNames foreignEntityName, Class<? extends CcpEntityConfigurator> configurationClass) {
		CcpJsonRepresentation key = getKey(foreignEntityName);
		String configurationClassName = configurationClass.getName();
		CcpJsonRepresentation foreignEntity = key.put(Fields.configurationClass, configurationClassName);
		List<CcpBulkItem> seeds = ENTITY.toBulkItems(foreignEntity, CcpBulkEntityOperationType.create);
		return seeds;
	}

	/**
	 * The entity seeded under the given name, built from the name of its configuration class: the caller uses it without
	 * importing the cost center that seeded it.
	 * @param foreignEntityName the name of the entity
	 * @return the entity, with every decorator of its configuration
	 */
	public static CcpEntity getEntity(JnForeignEntityNames foreignEntityName) {
		CcpJsonRepresentation key = getKey(foreignEntityName);
		CcpJsonRepresentation foreignEntity = ENTITY.getOneById(key);
		String configurationClassName = foreignEntity.getAsString(Fields.configurationClass);
		CcpStringDecorator configurationClassNameDecorator = new CcpStringDecorator(configurationClassName);
		CcpReflectionConstructorDecorator reflection = configurationClassNameDecorator.reflection();
		Class<?> configurationClass = reflection.forName();
		CcpEntityFactory factory = new CcpEntityFactory(configurationClass);
		CcpEntity entity = factory.entityInstance;
		return entity;
	}
}
