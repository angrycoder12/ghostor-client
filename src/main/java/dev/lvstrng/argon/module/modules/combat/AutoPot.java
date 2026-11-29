package dev.lvstrng.argon.module.modules.combat;

import dev.lvstrng.argon.Argon;
import dev.lvstrng.argon.event.events.TickListener;
import dev.lvstrng.argon.module.Category;
import dev.lvstrng.argon.module.Module;
import dev.lvstrng.argon.module.WorldStateResettable;
import dev.lvstrng.argon.module.setting.BooleanSetting;
import dev.lvstrng.argon.module.setting.NumberSetting;
import dev.lvstrng.argon.utils.EncryptedString;
import dev.lvstrng.argon.utils.InventoryUtils;
import dev.lvstrng.argon.utils.action.ActionCoordinator.RotationMode;
import dev.lvstrng.argon.utils.action.ActionCoordinator.UseMode;
import dev.lvstrng.argon.utils.action.ActionLifetime;
import dev.lvstrng.argon.utils.action.ActionPriorities;
import dev.lvstrng.argon.utils.action.ActionType;
import dev.lvstrng.argon.utils.rotation.Rotation;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.effect.MobEffects;

public final class AutoPot extends Module implements TickListener, WorldStateResettable {
	private final NumberSetting minHealth = new NumberSetting(EncryptedString.of("Min Health"), 1, 20, 10, 1);
	private final NumberSetting switchDelay = new NumberSetting(EncryptedString.of("Switch Delay"), 0, 10, 0, 1);
	private final NumberSetting throwDelay = new NumberSetting(EncryptedString.of("Throw Delay"), 0, 10, 0, 1);
	private final BooleanSetting goToPrevSlot = new BooleanSetting(EncryptedString.of("Switch Back"), true);
	private final BooleanSetting lookDown = new BooleanSetting(EncryptedString.of("Look Down"), true);

	private int switchClock, throwClock;
	private float prevPitch;

	public AutoPot() {
		super(EncryptedString.of("Auto Pot"),
				EncryptedString.of("Automatically throws health potions when low on health"),
				-1,
				Category.COMBAT);

		addSettings(minHealth, switchDelay, throwDelay, goToPrevSlot, lookDown);
	}

	private void reset() {
		switchClock = 0;
		throwClock = 0;
		prevPitch = Float.NaN;
	}

	@Override
	public void onEnable() {
		eventManager.add(TickListener.class, this);
		reset();
		super.onEnable();
	}

	@Override
	public void onDisable() {
		eventManager.remove(TickListener.class, this);
		restoreBorrowedState();
		super.onDisable();
	}

	@Override
	public void onTick() {
		if (mc.player == null || mc.level == null || mc.gameMode == null || !mc.player.isAlive()
				|| mc.gui.screen() != null) {
			restoreBorrowedState();
			return;
		}

		if (mc.player.getHealth() <= minHealth.getValueFloat()) {

			if (switchClock < switchDelay.getValue()) {
				switchClock++;
				return;
			}
			int potSlot = InventoryUtils.findSplash(MobEffects.INSTANT_HEALTH.value(), 1, 1);
			if (potSlot == -1) {
				restoreBorrowedState();
				return;
			}

			if (throwClock < throwDelay.getValueInt()) {
				throwClock++;
				return;
			}
			float pitchBeforeRequest = mc.player.getXRot();
			var coordinator = Argon.INSTANCE.getActionCoordinator();
			coordinator.requestHotbar(this, potSlot, ActionPriorities.EMERGENCY_USE,
					ActionLifetime.TIMED, 2, "AutoPot healing potion",
					goToPrevSlot.getValue(), null);
			if (lookDown.getValue()) {
				coordinator.requestRotation(this, new Rotation(mc.player.getYRot(), 90.0D),
						RotationMode.VISIBLE, ActionPriorities.EMERGENCY_USE,
						ActionLifetime.CURRENT_TICK, 1, "AutoPot look down", () -> {
							if (Float.isNaN(prevPitch)) prevPitch = pitchBeforeRequest;
						});
			}
			coordinator.requestUse(this, InteractionHand.MAIN_HAND, UseMode.SINGLE,
					ActionPriorities.EMERGENCY_USE, ActionLifetime.CURRENT_TICK, 1,
					"AutoPot throw", lookDown.getValue(), true, () -> {
						if (!InventoryUtils.isThatSplash(MobEffects.INSTANT_HEALTH.value(), 1, 1, mc.player.getMainHandItem())
								|| mc.player.getHealth() > minHealth.getValueFloat()) {
							restorePitch();
							return false;
						}
						InteractionResult result = mc.gameMode.useItem(mc.player, InteractionHand.MAIN_HAND);
						if (result.consumesAction()) {
							mc.player.swing(InteractionHand.MAIN_HAND);
							throwClock = 0;
							switchClock = 0;
						}
						restorePitch();
						return result.consumesAction();
					});
		} else restoreBorrowedState();
	}

	private void restoreBorrowedState() {
		if (Argon.INSTANCE != null && Argon.INSTANCE.getActionCoordinator() != null) {
			Argon.INSTANCE.getActionCoordinator().release(this, ActionType.USE);
			Argon.INSTANCE.getActionCoordinator().release(this, ActionType.HOTBAR);
		}
		restorePitch();
		reset();
	}

	private void restorePitch() {
		if (Argon.INSTANCE != null && Argon.INSTANCE.getActionCoordinator() != null)
			Argon.INSTANCE.getActionCoordinator().release(this, ActionType.ROTATION);
		if (!Float.isNaN(prevPitch) && mc.player != null && mc.player.getXRot() == 90.0F)
			mc.player.setXRot(prevPitch);
		prevPitch = Float.NaN;
	}

	@Override
	public void resetWorldState() {
		restoreBorrowedState();
	}
}
