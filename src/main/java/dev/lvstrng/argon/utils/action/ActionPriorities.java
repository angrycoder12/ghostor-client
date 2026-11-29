package dev.lvstrng.argon.utils.action;

/**
 * Central ownership policy. Higher values win. The names describe intent so new
 * modules do not invent unrelated priority scales.
 */
public final class ActionPriorities {
	public static final int BACKGROUND = 10;
	public static final int PASSIVE_ASSIST = 40;
	public static final int MOVEMENT_ASSIST = 50;
	public static final int MOVEMENT_ENHANCEMENT = 58;
	public static final int AUTOMATIC_COMBAT = 65;
	public static final int USER_TRIGGERED = 72;
	public static final int PLACEMENT = 78;
	public static final int EXCLUSIVE_MOVEMENT = 82;
	public static final int IMMEDIATE_COMBAT = 88;
	public static final int EMERGENCY_USE = 96;
	public static final int LIFE_SAVING = 100;

	private ActionPriorities() {}
}
