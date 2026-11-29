package dev.lvstrng.argon.module.modules.combat;

import dev.lvstrng.argon.Argon;
import dev.lvstrng.argon.utils.action.ActionCoordinator;
import dev.lvstrng.argon.utils.action.ActionPriorities;
import dev.lvstrng.argon.utils.action.ActionLifetime;
import dev.lvstrng.argon.utils.rotation.Rotation;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import dev.lvstrng.argon.event.events.TickListener;
import dev.lvstrng.argon.module.Category;
import dev.lvstrng.argon.module.Module;
import dev.lvstrng.argon.module.WorldStateResettable;
import dev.lvstrng.argon.module.setting.BooleanSetting;
import dev.lvstrng.argon.utils.EncryptedString;
import dev.lvstrng.argon.utils.PlacementUtils;
import dev.lvstrng.argon.utils.WorldUtils;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;

public final class Clutch extends Module implements TickListener, WorldStateResettable {
	private final BooleanSetting onlySword = new BooleanSetting(
			EncryptedString.of("Only sword"), true);

	private long lastPlaceAt;
	private LocalPlayer observedPlayer;

	public Clutch() {
		super(EncryptedString.of("Clutch"),
				EncryptedString.of("Attempts to save you from falling by placing blocks or using items"),
				-1,
				Category.COMBAT);
		addSettings(onlySword);
	}

	@Override
	public void onEnable() {
		eventManager.add(TickListener.class, this);
		resetForPlayer();
		super.onEnable();
	}

	@Override
	public void onDisable() {
		eventManager.remove(TickListener.class, this);
		lastPlaceAt = 0L;
		observedPlayer = null;
		super.onDisable();
	}

	@Override
	public void onTick() {
		if (mc.player == null || mc.level == null || mc.gui.screen() != null) {
			observedPlayer = null;
			return;
		}

		if (observedPlayer != mc.player) {
			resetForPlayer();
		}

		if (!shouldClutch()) {
			return;
		}

		if (onlySword.getValue() && !WorldUtils.isSword(mc.player.getMainHandItem()))
			return;
		placeBlockUnder();
	}

	private boolean shouldClutch() {
		return mc.player.isAlive()
				&& !mc.player.onGround()
				&& mc.player.fallDistance >= 3.0F
				&& mc.player.getDeltaMovement().y < -0.05D;
	}

	private void placeBlockUnder() {
		long now = System.currentTimeMillis();
		if (now - lastPlaceAt < 100L) {
			return;
		}

		int slot = PlacementUtils.findBlockSlot();
		if (slot < 0) {
			return;
		}

		BlockPos under = BlockPos.containing(mc.player.getX(), mc.player.getY() - 1.0D, mc.player.getZ());
		PlacementUtils.PlacementTarget target = PlacementUtils.findSupport(under);
		if (target == null) {
			return;
		}

		float[] rotations = PlacementUtils.rotations(target);
		var coordinator = Argon.INSTANCE.getActionCoordinator();
		coordinator.requestHotbar(this, slot, ActionPriorities.LIFE_SAVING, ActionLifetime.CURRENT_TICK, 1, "Clutch block");
		coordinator.requestRotation(this, new Rotation(rotations[0], rotations[1]), ActionCoordinator.RotationMode.SILENT,
				ActionPriorities.LIFE_SAVING, ActionLifetime.CURRENT_TICK, 1, "Clutch block face");
		coordinator.requestUse(this, InteractionHand.MAIN_HAND, ActionCoordinator.UseMode.SINGLE,
				ActionPriorities.LIFE_SAVING, ActionLifetime.CURRENT_TICK, 1, "Clutch placement", true, true, () -> {
					if (!shouldClutch() || !(mc.player.getMainHandItem().getItem() instanceof BlockItem)
							|| !target.equals(PlacementUtils.findSupport(under))) return false;
					var point = Vec3.atCenterOf(target.support()).relative(target.face(), 0.5);
					if (!WorldUtils.placeBlock(new BlockHitResult(point, target.face(), target.support(), false), true)) return false;
					lastPlaceAt = now;
					return true;
				});
	}

	private void resetForPlayer() {
		observedPlayer = mc.player;
		lastPlaceAt = 0L;
	}

	@Override
	public void resetWorldState() {
		observedPlayer = null;
		lastPlaceAt = 0L;
	}
}
