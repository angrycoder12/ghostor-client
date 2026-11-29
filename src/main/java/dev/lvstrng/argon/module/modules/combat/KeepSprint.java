package dev.lvstrng.argon.module.modules.combat;

import dev.lvstrng.argon.module.Category;
import dev.lvstrng.argon.module.Module;
import dev.lvstrng.argon.module.setting.BooleanSetting;
import dev.lvstrng.argon.module.setting.NumberSetting;
import dev.lvstrng.argon.utils.EncryptedString;

public final class KeepSprint extends Module {
	private static KeepSprint active;
	private final BooleanSetting keepSprintState = new BooleanSetting("Keep Sprint State", true);
	private final NumberSetting retainMotion = new NumberSetting("Retain Motion", 0, 100, 100, 5)
			.setDescription("Percent of pre-attack horizontal speed retained");

	public KeepSprint() {
		super(EncryptedString.of("Keep Sprint"),
				EncryptedString.of("Keeps sprinting momentum after attacks"), -1, Category.COMBAT);
		addSettings(keepSprintState, retainMotion);
	}

	@Override
	public void onEnable() {
		active = this;
	}

	@Override
	public void onDisable() {
		if (active == this) active = null;
	}

	public static KeepSprint enabledInstance() {
		return active != null && active.isEnabled() ? active : null;
	}

	public boolean keepSprintState() { return keepSprintState.getValue(); }
	public double retainedMotion() { return retainMotion.getValue() / 100.0D; }
}
