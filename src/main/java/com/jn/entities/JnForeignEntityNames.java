package com.jn.entities;

/**
 * The entities of one cost center that another cost center needs (since 2026-12-03), each one found by its name in
 * {@code jn_foreign_entity} ({@link JnEntityForeignEntity}), seeded by the cost center that owns it.
 */
public enum JnForeignEntityNames {
	/**
	 * The passwords of the users ({@code js_login_password}, seeded by js): the command {@code /receiveMessages} of the user
	 * bot (vis) asks the user without a password to register first.
	 */
	loginPassword,
	;
}
