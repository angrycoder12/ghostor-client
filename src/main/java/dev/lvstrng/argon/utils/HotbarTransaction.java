package dev.lvstrng.argon.utils;

import static dev.lvstrng.argon.Argon.mc;

/**
 * Small scoped hotbar switch. Closing the transaction restores exactly the slot
 * which was selected when it began, even when the interaction fails.
 */
public final class HotbarTransaction implements AutoCloseable {
	private final int previousSlot;
	private final boolean restore;
	private final int requestedSlot;
	private final net.minecraft.client.player.LocalPlayer owner;
	private boolean valid;
	private boolean closed;

	private HotbarTransaction(int requestedSlot, boolean restore) {
		this.previousSlot = mc.player == null ? -1 : mc.player.getInventory().getSelectedSlot();
		this.restore = restore;
		this.owner = mc.player;
		this.requestedSlot = requestedSlot;
		this.valid = mc.player != null && mc.gameMode != null && requestedSlot >= 0 && requestedSlot < 9;
		if (valid && requestedSlot != previousSlot) InventoryUtils.setInvSlot(requestedSlot);
	}

	public static HotbarTransaction select(int slot, boolean restore) {
		return new HotbarTransaction(slot, restore);
	}

	public boolean isValid() {
		return valid && !closed && mc.player != null && mc.gameMode != null;
	}

	@Override
	public void close() {
		if (closed) return;
		closed = true;
		if (restore && valid && mc.player != null && mc.gameMode != null
				&& previousSlot >= 0 && previousSlot < 9
				&& owner == mc.player && previousSlot != requestedSlot && mc.player.getInventory().getSelectedSlot() == requestedSlot) {
			InventoryUtils.setInvSlot(previousSlot);
		}
		valid = false;
	}
}
