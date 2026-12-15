package com.jn.business.data.exclusion;

import com.ccp.process.CcpProcessStatus;

/** Statuses of the request for the exclusion of data refused before being saved. */
public enum JnProcessStatusDataExclusionRequest implements CcpProcessStatus {
	/** Status 409: the same request (e-mail and token) is already pending or was already solved. */
	requestAlreadyMade(409),
	;

	/** The HTTP status code. */
	public final int status;

	/**
	 * Associates the HTTP status code.
	 * @param status the HTTP status code
	 */
	private JnProcessStatusDataExclusionRequest(int status) {
		this.status = status;
	}

	/**
	 * Returns the HTTP status code.
	 * @return the status code
	 */
	public int asNumber() {
		return this.status;
	}
}
