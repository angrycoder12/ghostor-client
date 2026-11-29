package dev.lvstrng.argon.module.modules.combat;

import dev.lvstrng.argon.event.events.TickListener;
import dev.lvstrng.argon.module.WorldStateResettable;
import dev.lvstrng.argon.module.Category;
import dev.lvstrng.argon.module.Module;
import dev.lvstrng.argon.module.setting.NumberSetting;
import dev.lvstrng.argon.utils.EncryptedString;
import dev.lvstrng.argon.utils.MathUtils;

public final class AutoJumpReset extends Module implements TickListener, WorldStateResettable {
	private int previousHurtTime;
	private final NumberSetting chance = new NumberSetting(EncryptedString.of("Chance"), 0, 100, 100, 1);

	public AutoJumpReset() {
		super(EncryptedString.of("Auto Jump Reset"),
				EncryptedString.of("Automatically jumps for you when you get hit so you take less knockback (not good for crystal pvp)"),
				-1,
				Category.COMBAT);
		addSettings(chance);
	}

	@Override
	public void onEnable() {
		previousHurtTime = mc.player == null ? 0 : mc.player.hurtTime;
		eventManager.add(TickListener.class, this);
		super.onEnable();
	}

	@Override
	public void onDisable() {
		eventManager.remove(TickListener.class, this);
		super.onDisable();
	}

	@Override
	public void onTick() {
		if (mc.player == null) { resetWorldState(); return; }
		boolean newHit = mc.player.hurtTime > previousHurtTime;
		previousHurtTime = mc.player.hurtTime;
		if (mc.gui.screen() != null || mc.player.isUsingItem() || !mc.player.isAlive()) return;
		if (newHit
				&& mc.player.onGround() && MathUtils.randomInt(1, 100) <= chance.getValueInt())
			mc.player.jumpFromGround();
	}

	@Override public void resetWorldState() { previousHurtTime = 0; }
}
