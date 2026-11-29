package dev.lvstrng.argon.module.modules.misc;

import dev.lvstrng.argon.Argon;
import dev.lvstrng.argon.event.events.TickListener;
import dev.lvstrng.argon.module.Category;
import dev.lvstrng.argon.module.Module;
import dev.lvstrng.argon.module.WorldStateResettable;
import dev.lvstrng.argon.module.setting.BooleanSetting;
import dev.lvstrng.argon.module.setting.KeybindSetting;
import dev.lvstrng.argon.module.setting.NumberSetting;
import dev.lvstrng.argon.utils.EncryptedString;
import dev.lvstrng.argon.utils.KeyUtils;
import dev.lvstrng.argon.utils.action.ActionCoordinator.UseMode;
import dev.lvstrng.argon.utils.action.ActionLifetime;
import dev.lvstrng.argon.utils.action.ActionPriorities;
import dev.lvstrng.argon.utils.action.ActionType;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.item.Items;

public final class KeyPearl extends Module implements TickListener, WorldStateResettable {
    private final KeybindSetting activateKey = new KeybindSetting(EncryptedString.of("Activate Key"), -1, false);
    private final NumberSetting delay = new NumberSetting(EncryptedString.of("Delay"), 0, 20, 0, 1);
    private final BooleanSetting switchBack = new BooleanSetting(EncryptedString.of("Switch Back"), true);
    private final NumberSetting switchDelay = new NumberSetting(EncryptedString.of("Switch Delay"), 0, 20, 0, 1)
            .setDescription(EncryptedString.of("Delay after throwing pearl before switching back"));

    private boolean active, hasActivated;
    private int clock, switchClock;

    public KeyPearl() {
        super(EncryptedString.of("Key Pearl"), EncryptedString.of("Switches to an ender pearl and throws it when you press a bind"), -1, Category.MISC);
        addSettings(activateKey, delay, switchBack, switchDelay);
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
		cancelSequence(true);
        super.onDisable();
    }

	@Override
	public void resetWorldState() {
		cancelSequence(true);
	}

    @Override
    public void onTick() {
		if (mc.player == null || mc.level == null || mc.gameMode == null)
			return;
		if (mc.player.isDeadOrDying()) {
			cancelSequence(true);
			return;
		}
		if(mc.gui.screen() != null) {
			cancelSequence(true);
            return;
		}

		if(activateKey.getKey() >= 0 && KeyUtils.isKeyPressed(activateKey.getKey())) {
            active = true;
        }

        if(active) {
			int pearlSlot = findPearlSlot();
			if (pearlSlot < 0) {
				cancelSequence(true);
				return;
			}
			var coordinator = Argon.INSTANCE.getActionCoordinator();
			coordinator.requestHotbar(this, pearlSlot, ActionPriorities.USER_TRIGGERED,
					ActionLifetime.TIMED, 2, "KeyPearl selected pearl",
					switchBack.getValue(), null);

            if(clock < delay.getValueInt()) {
                clock++;
                return;
            }

            if(!hasActivated) {
				coordinator.requestUse(this, InteractionHand.MAIN_HAND, UseMode.SINGLE,
						ActionPriorities.USER_TRIGGERED, ActionLifetime.CURRENT_TICK, 1,
						"KeyPearl throw", false, true, () -> {
							InteractionResult result = mc.gameMode.useItem(mc.player, InteractionHand.MAIN_HAND);
							if (result.consumesAction()) {
								mc.player.swing(InteractionHand.MAIN_HAND);
								hasActivated = true;
							}
							return result.consumesAction();
						});
				return;
            }

            if(switchBack.getValue())
                switchBack();
            else reset();
        }
    }

    private void switchBack() {
        if(switchClock < switchDelay.getValueInt()) {
            switchClock++;
            return;
        }

		Argon.INSTANCE.getActionCoordinator().release(this, ActionType.HOTBAR);
        reset();
    }

    private void reset() {
        clock = 0;
        switchClock = 0;
        active = false;
        hasActivated = false;
    }

	private void cancelSequence(boolean restoreSlot) {
		if (Argon.INSTANCE != null && Argon.INSTANCE.getActionCoordinator() != null) {
			Argon.INSTANCE.getActionCoordinator().release(this, ActionType.USE);
			Argon.INSTANCE.getActionCoordinator().release(this, ActionType.HOTBAR);
		}
		reset();
	}

	private int findPearlSlot() {
		for (int slot = 0; slot < 9; slot++) {
			if (mc.player.getInventory().getItem(slot).is(Items.ENDER_PEARL)) return slot;
		}
		return -1;
	}
}
