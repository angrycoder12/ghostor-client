package dev.lvstrng.argon.module.modules.combat;

import dev.lvstrng.argon.event.events.TickListener;
import dev.lvstrng.argon.module.Category;
import dev.lvstrng.argon.module.Module;
import dev.lvstrng.argon.module.WorldStateResettable;
import dev.lvstrng.argon.module.setting.BooleanSetting;
import dev.lvstrng.argon.module.setting.NumberSetting;
import dev.lvstrng.argon.utils.EncryptedString;
import dev.lvstrng.argon.utils.InventoryUtils;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.protocol.game.ServerboundPlayerActionPacket;
import net.minecraft.world.item.Items;

public final class TotemOffhand extends Module implements TickListener, WorldStateResettable {
    private final NumberSetting switchDelay = new NumberSetting(EncryptedString.of("Switch Delay"), 0, 5, 0, 1);
    private final NumberSetting equipDelay = new NumberSetting(EncryptedString.of("Equip Delay"), 1, 5, 1, 1);
    private final BooleanSetting switchBack = new BooleanSetting(EncryptedString.of("Switch Back"), false);

    private int switchClock, equipClock, switchBackClock;
    private int borrowedSlot = -1;
    private int previousSlot = -1;
    private boolean sent;

    public TotemOffhand() {
        super(EncryptedString.of("Totem Offhand"), EncryptedString.of("Switches to your totem slot and offhands a totem if you dont have one already"), -1, Category.COMBAT);
        addSettings(switchDelay, equipDelay, switchBack);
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
		finish(switchBack.getValue());
        super.onDisable();
    }

    @Override
    public void onTick() {
		if (mc.player == null || !mc.player.isAlive()) {
			finish(mc.player != null && switchBack.getValue());
			return;
		}
		if(mc.gui.screen() != null) {
			finish(switchBack.getValue());
			return;
		}

		if (sent) {
			if (mc.player.getOffhandItem().is(Items.TOTEM_OF_UNDYING) || ++switchBackClock >= 20)
				finish(switchBack.getValue());
			return;
		}
		if (mc.player.getOffhandItem().is(Items.TOTEM_OF_UNDYING) || mc.getConnection() == null) {
			finish(switchBack.getValue());
			return;
		}
		if (switchClock++ < switchDelay.getValueInt()) return;
		if (borrowedSlot < 0) {
			previousSlot = mc.player.getInventory().getSelectedSlot();
			if (!InventoryUtils.selectItemFromHotbar(Items.TOTEM_OF_UNDYING)) { reset(); return; }
			borrowedSlot = mc.player.getInventory().getSelectedSlot();
		}
		if (mc.player.getInventory().getSelectedSlot() != borrowedSlot || !mc.player.getMainHandItem().is(Items.TOTEM_OF_UNDYING)) {
			finish(switchBack.getValue());
			return;
		}
		if (equipClock++ < equipDelay.getValueInt()) return;
		mc.getConnection().send(new ServerboundPlayerActionPacket(
				ServerboundPlayerActionPacket.Action.SWAP_ITEM_WITH_OFFHAND, BlockPos.ZERO, Direction.DOWN));
		sent = true;
	}

	private void finish(boolean restoreSlot) {
		if (restoreSlot && previousSlot >= 0 && mc.player != null && mc.player.getInventory().getSelectedSlot() == borrowedSlot)
			InventoryUtils.setInvSlot(previousSlot);
		reset();
	}

    public void reset() {
        switchClock = 0;
        equipClock = 0;
        switchBackClock = 0;
        previousSlot = -1;

        sent = false;
        borrowedSlot = -1;
    }

	@Override
	public void resetWorldState() {
		// setLevel is hooked at HEAD, so restore the borrowed hotbar slot while the
		// old player state is still available, then discard the transaction.
		finish(switchBack.getValue());
	}
}
