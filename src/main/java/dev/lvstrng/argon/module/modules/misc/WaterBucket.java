package dev.lvstrng.argon.module.modules.misc;

import dev.lvstrng.argon.Argon;
import dev.lvstrng.argon.event.events.TickListener;
import dev.lvstrng.argon.module.Category;
import dev.lvstrng.argon.module.Module;
import dev.lvstrng.argon.module.WorldStateResettable;
import dev.lvstrng.argon.module.setting.NumberSetting;
import dev.lvstrng.argon.utils.EncryptedString;
import dev.lvstrng.argon.utils.action.ActionCoordinator.UseMode;
import dev.lvstrng.argon.utils.action.ActionLifetime;
import dev.lvstrng.argon.utils.action.ActionPriorities;
import dev.lvstrng.argon.utils.action.ActionType;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.BlockHitResult;

/** Crow's automatic MLG-water helper, preserving its look-down and void-check conditions. */
public final class WaterBucket extends Module implements TickListener, WorldStateResettable {
	private final NumberSetting fallDistance = new NumberSetting(
			EncryptedString.of("Fall dist"), 1.0D, 10.0D, 3.0D, 0.1D);
	private boolean handling;
	private int bucketSlot = -1;

	public WaterBucket() {
		super(EncryptedString.of("Water bucket"),
				EncryptedString.of("Auto MLG water. Disabled in the Nether."),
				-1,
				Category.MISC);
		addSettings(fallDistance);
	}

	@Override
	public void onEnable() {
		handling = false;
		bucketSlot = -1;
		if (isInNether()) {
			setEnabled(false);
			return;
		}
		eventManager.add(TickListener.class, this);
		super.onEnable();
	}

	@Override
	public void onDisable() {
		eventManager.remove(TickListener.class, this);
		cancelHandling(true);
		super.onDisable();
	}

	@Override
	public void resetWorldState() {
		cancelHandling(true);
	}

	@Override
	public void onTick() {
		if (mc.player == null || mc.level == null || mc.gameMode == null || mc.isPaused()) {
			cancelHandling(mc.player != null && mc.gameMode != null);
			return;
		}
		if (mc.player.isDeadOrDying()) {
			cancelHandling(true);
			return;
		}
		if (isInNether()) {
			setEnabled(false);
			return;
		}

		if (isInTriggerPosition()) {
			bucketSlot = findHotbar(Items.WATER_BUCKET);
			if (bucketSlot >= 0) handling = true;
		}
		if (!handling) return;

		var coordinator = Argon.INSTANCE.getActionCoordinator();
		if (bucketSlot < 0 || (!contains(mc.player.getInventory().getItem(bucketSlot), Items.WATER_BUCKET)
				&& !contains(mc.player.getInventory().getItem(bucketSlot), Items.BUCKET))) {
			bucketSlot = findHotbar(Items.WATER_BUCKET);
			if (bucketSlot < 0) bucketSlot = findHotbar(Items.BUCKET);
		}
		if (bucketSlot < 0) {
			cancelHandling(true);
			return;
		}
		coordinator.requestHotbar(this, bucketSlot, ActionPriorities.LIFE_SAVING,
				ActionLifetime.TIMED, 2, "WaterBucket clutch slot");
		performMlg();
		if (mc.player.onGround() || mc.player.getDeltaMovement().y > 0.0D) resetAfterFall();
	}

	private boolean isInTriggerPosition() {
		if (mc.player.getDeltaMovement().y >= -0.6D || mc.player.onGround()
				|| mc.player.getAbilities().flying || mc.player.getAbilities().instabuild
				|| handling || mc.player.fallDistance <= fallDistance.getValueFloat()) {
			return false;
		}

		BlockPos playerPos = mc.player.blockPosition();
		for (int distance = 1; distance < 3; distance++) {
			BlockPos below = playerPos.below(distance);
			if (mc.level.getBlockState(below).isFaceSturdy(mc.level, below, Direction.UP)) return false;
		}
		return true;
	}

	private void performMlg() {
		if (mc.player.getXRot() < 70.0F) return;
		if (mc.hitResult instanceof BlockHitResult hit && hit.getDirection() == Direction.UP) {
			Argon.INSTANCE.getActionCoordinator().requestUse(this, InteractionHand.MAIN_HAND,
					UseMode.SINGLE, ActionPriorities.LIFE_SAVING, ActionLifetime.CURRENT_TICK, 1,
					"WaterBucket place water", false, true, () -> {
						if (!contains(mc.player.getMainHandItem(), Items.WATER_BUCKET)) return false;
						return mc.gameMode.useItem(mc.player, InteractionHand.MAIN_HAND).consumesAction();
					});
		}
	}

	private void resetAfterFall() {
		if (contains(mc.player.getMainHandItem(), Items.BUCKET)) {
			Argon.INSTANCE.getActionCoordinator().requestUse(this, InteractionHand.MAIN_HAND,
					UseMode.SINGLE, ActionPriorities.LIFE_SAVING, ActionLifetime.CURRENT_TICK, 1,
					"WaterBucket collect water", false, true, () -> {
						boolean used = mc.gameMode.useItem(mc.player, InteractionHand.MAIN_HAND).consumesAction();
						cancelHandling(true);
						return used;
					});
			return;
		}
		cancelHandling(true);
	}

	private void cancelHandling(boolean restoreSlot) {
		if (Argon.INSTANCE != null && Argon.INSTANCE.getActionCoordinator() != null) {
			Argon.INSTANCE.getActionCoordinator().release(this, ActionType.USE);
			Argon.INSTANCE.getActionCoordinator().release(this, ActionType.HOTBAR);
		}
		handling = false;
		bucketSlot = -1;
	}

	private boolean isInNether() {
		return mc.level != null && mc.level.dimension() == Level.NETHER;
	}

	private static boolean contains(ItemStack stack, Item item) {
		return stack != null && !stack.isEmpty() && stack.is(item);
	}

	private int findHotbar(Item item) {
		for (int slot = 0; slot < 9; slot++) {
			if (contains(mc.player.getInventory().getItem(slot), item)) return slot;
		}
		return -1;
	}
}
