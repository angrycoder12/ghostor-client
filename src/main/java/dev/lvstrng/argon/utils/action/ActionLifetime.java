package dev.lvstrng.argon.utils.action;

/** Lifetime of an ownership request. */
public enum ActionLifetime {
	/** Valid only for the client tick in which it was submitted. */
	CURRENT_TICK,
	/** Valid for a bounded number of client ticks. */
	TIMED,
	/** Valid until explicitly released, with a coordinator failsafe timeout. */
	UNTIL_RELEASED
}
