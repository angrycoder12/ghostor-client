package dev.lvstrng.argon.module.modules.combat;

import dev.lvstrng.argon.Argon;
import dev.lvstrng.argon.event.events.TickListener;
import dev.lvstrng.argon.module.Category;
import dev.lvstrng.argon.module.Module;
import dev.lvstrng.argon.module.WorldStateResettable;
import dev.lvstrng.argon.module.setting.BooleanSetting;
import dev.lvstrng.argon.module.setting.ModeSetting;
import dev.lvstrng.argon.module.setting.NumberSetting;
import dev.lvstrng.argon.utils.EncryptedString;
import dev.lvstrng.argon.utils.PlacementUtils;
import dev.lvstrng.argon.utils.WorldUtils;
import dev.lvstrng.argon.utils.action.ActionCoordinator.RotationMode;
import dev.lvstrng.argon.utils.action.ActionCoordinator.UseMode;
import dev.lvstrng.argon.utils.action.ActionLifetime;
import dev.lvstrng.argon.utils.action.ActionPriorities;
import dev.lvstrng.argon.utils.action.ActionType;
import dev.lvstrng.argon.utils.combat.AnchorCombatPlanner;
import dev.lvstrng.argon.utils.combat.AnchorCombatPlanner.Plan;
import dev.lvstrng.argon.utils.combat.AnchorCombatPlanner.Rules;
import dev.lvstrng.argon.utils.combat.PositionPrediction;
import dev.lvstrng.argon.utils.rotation.Rotation;
import java.util.Comparator;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.util.Mth;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.attribute.EnvironmentAttributes;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.RespawnAnchorBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;

/** Damage-aware respawn-anchor combat for dimensions where anchors explode. */
public final class AutoAnchor extends Module implements TickListener, WorldStateResettable {
	private final NumberSetting targetRange = new NumberSetting("Target Range", 2, 12, 8, 0.25);
	private final NumberSetting actionRange = new NumberSetting("Action Range", 2, 6, 4.5, 0.25);
	private final NumberSetting minimumDamage = new NumberSetting("Minimum Damage", 0, 36, 6, 0.5);
	private final NumberSetting maximumSelfDamage = new NumberSetting("Maximum Self Damage", 0, 36, 8, 0.5);
	private final BooleanSetting antiSuicide = new BooleanSetting("Anti Suicide", true);
	private final BooleanSetting predictMovement = new BooleanSetting("Predict Movement", true);
	private final NumberSetting predictionTicks = new NumberSetting("Prediction Ticks", 0, 5, 1, 1)
			.visibleWhen(predictMovement::getValue);
	private final ModeSetting<Priority> priority = new ModeSetting<>("Priority", Priority.DAMAGE, Priority.class);
	private final BooleanSetting useExistingAnchors = new BooleanSetting("Use Existing Anchors", true);
	private final BooleanSetting rotate = new BooleanSetting("Rotate", true);
	private final BooleanSetting swing = new BooleanSetting("Swing", true);
	private final BooleanSetting switchBack = new BooleanSetting("Switch Back", true);
	private final NumberSetting placeDelay = new NumberSetting("Place Delay", 0, 20, 1, 1);
	private final NumberSetting chargeDelay = new NumberSetting("Charge Delay", 0, 20, 1, 1);
	private final NumberSetting detonateDelay = new NumberSetting("Detonate Delay", 0, 20, 1, 1);

	private BlockPos activePos;
	private Player target;
	private int timer;

	public AutoAnchor() {
		super(EncryptedString.of("Auto Anchor"),
				EncryptedString.of("Places, charges, and safely detonates respawn anchors"), -1,
				Category.COMBAT);
		addSettings(targetRange, actionRange, minimumDamage, maximumSelfDamage, antiSuicide,
				predictMovement, predictionTicks, priority, useExistingAnchors, rotate, swing,
				switchBack, placeDelay, chargeDelay, detonateDelay);
	}

	@Override
	public void onEnable() {
		eventManager.add(TickListener.class, this);
		resetWorldState();
	}

	@Override
	public void onDisable() {
		eventManager.remove(TickListener.class, this);
		resetWorldState();
	}

	@Override
	public void onTick() {
		if (!ready()) {
			activePos = null;
			target = null;
			return;
		}
		if (timer > 0) {
			timer--;
			return;
		}

		target = selectTarget();
		if (target == null) {
			activePos = null;
			return;
		}

		if (!isCandidateStillValid(activePos, target)) activePos = selectPosition(target);
		if (activePos == null) return;

		BlockState state = mc.level.getBlockState(activePos);
		if (state.isAir()) {
			int anchorSlot = findHotbar(Items.RESPAWN_ANCHOR);
			PlacementUtils.PlacementTarget placement = PlacementUtils.findSupport(activePos);
			if (anchorSlot < 0 || placement == null) {
				activePos = null;
				return;
			}
			float[] rotations = PlacementUtils.rotations(placement);
			requestPlacement(placement, anchorSlot, rotations);
			return;
		}

		if (!state.is(Blocks.RESPAWN_ANCHOR)) {
			activePos = null;
			return;
		}

		int charges = state.getValue(RespawnAnchorBlock.CHARGE);
		if (charges <= 0) {
			int glowstoneSlot = findHotbar(Items.GLOWSTONE);
			if (glowstoneSlot < 0) return;
			interactAnchor(activePos, glowstoneSlot, chargeDelay.getValueInt(), false);
			return;
		}

		int detonatorSlot = findDetonatorSlot();
		if (detonatorSlot < 0) return;
		interactAnchor(activePos, detonatorSlot, detonateDelay.getValueInt(), true);
	}

	private boolean ready() {
		if (mc.player == null || mc.level == null || mc.gameMode == null || mc.gui.screen() != null
				|| mc.player.isDeadOrDying()) return false;
		// In dimensions where anchors work normally, using a charged anchor sets spawn instead of exploding.
		return !Boolean.TRUE.equals(mc.level.environmentAttributes()
				.getDimensionValue(EnvironmentAttributes.RESPAWN_ANCHOR_WORKS));
	}

	private Player selectTarget() {
		return mc.level.players().stream()
				.filter(WorldUtils::isValidCombatAttackTarget)
				.filter(player -> player.distanceTo(mc.player) <= targetRange.getValue())
				.min(Comparator.comparingDouble(player -> player.distanceToSqr(mc.player)))
				.orElse(null);
	}

	private BlockPos selectPosition(Player player) {
		Vec3 predicted = predictMovement.getValue()
				? PositionPrediction.predict(player, predictionTicks.getValueInt(), true)
				: player.position();
		AABB predictedBox = player.getBoundingBox().move(predicted.subtract(player.position()));
		BlockPos center = BlockPos.containing(predicted);
		Plan best = AnchorCombatPlanner.findBest(player, predicted, predictedBox,
				center, 2, -1, 2, plannerRules());
		return best == null ? null : best.pos();
	}

	private Rules plannerRules() {
		return new Rules(actionRange.getValue(), minimumDamage.getValueFloat(),
				maximumSelfDamage.getValueFloat(), antiSuicide.getValue(),
				useExistingAnchors.getValue(), priority.isMode(Priority.DAMAGE) ? 0.0D : 0.75D,
				0.0D);
	}

	private boolean isCandidateStillValid(BlockPos pos, Player player) {
		if (pos == null || player == null || !WorldUtils.isValidCombatAttackTarget(player)) return false;
		Vec3 predicted = predictMovement.getValue()
				? PositionPrediction.predict(player, predictionTicks.getValueInt(), true)
				: player.position();
		AABB box = player.getBoundingBox().move(predicted.subtract(player.position()));
		Rules validationRules = useExistingAnchors.getValue() ? plannerRules()
				: new Rules(actionRange.getValue(), minimumDamage.getValueFloat(),
				maximumSelfDamage.getValueFloat(), antiSuicide.getValue(), true,
				priority.isMode(Priority.DAMAGE) ? 0.0D : 0.75D, 0.0D);
		return AnchorCombatPlanner.evaluate(player, predicted, box, pos, validationRules) != null;
	}

	private void requestPlacement(PlacementUtils.PlacementTarget placement, int slot, float[] angles) {
		var coordinator = Argon.INSTANCE.getActionCoordinator();
		coordinator.requestHotbar(this, slot, ActionPriorities.IMMEDIATE_COMBAT,
				ActionLifetime.TIMED, 2, "AutoAnchor anchor slot", switchBack.getValue(), null);
		if (rotate.getValue()) coordinator.requestRotation(this,
				new Rotation(angles[0], angles[1]), RotationMode.SILENT,
				ActionPriorities.IMMEDIATE_COMBAT, ActionLifetime.TIMED, 2,
				"AutoAnchor place rotation");
		coordinator.requestUse(this, InteractionHand.MAIN_HAND, UseMode.SINGLE,
				ActionPriorities.IMMEDIATE_COMBAT, ActionLifetime.CURRENT_TICK, 1,
				"AutoAnchor place", rotate.getValue(), true, () -> {
					if (!ready() || !mc.player.getMainHandItem().is(Items.RESPAWN_ANCHOR)
							|| !isCandidateStillValid(placement.target(), target) || !mc.level.getBlockState(placement.target()).isAir()) return false;
					BlockHitResult hit = new BlockHitResult(Vec3.atCenterOf(placement.support()),
							placement.face(), placement.support(), false);
					InteractionResult result = mc.gameMode.useItemOn(mc.player, InteractionHand.MAIN_HAND, hit);
					if (result.consumesAction()) {
						if (swing.getValue()) mc.player.swing(InteractionHand.MAIN_HAND);
						timer = placeDelay.getValueInt();
					}
					return result.consumesAction();
				});
	}

	private void interactAnchor(BlockPos pos, int slot, int nextDelay, boolean finishPosition) {
		var coordinator = Argon.INSTANCE.getActionCoordinator();
		coordinator.requestHotbar(this, slot, ActionPriorities.IMMEDIATE_COMBAT,
				ActionLifetime.TIMED, 2, "AutoAnchor interaction slot", switchBack.getValue(), null);
		if (rotate.getValue()) {
			float[] angles = rotationsTo(Vec3.atCenterOf(pos));
			coordinator.requestRotation(this, new Rotation(angles[0], angles[1]),
					RotationMode.SILENT, ActionPriorities.IMMEDIATE_COMBAT,
					ActionLifetime.TIMED, 2, "AutoAnchor interaction rotation");
		}
		coordinator.requestUse(this, InteractionHand.MAIN_HAND, UseMode.SINGLE,
				ActionPriorities.IMMEDIATE_COMBAT, ActionLifetime.CURRENT_TICK, 1,
				"AutoAnchor interact", rotate.getValue(), true, () -> {
					if (!ready() || !isCandidateStillValid(pos, target)) return false;
					BlockState state = mc.level.getBlockState(pos);
					if (!state.is(Blocks.RESPAWN_ANCHOR) || (state.getValue(RespawnAnchorBlock.CHARGE) > 0) != finishPosition
							|| mc.player.getMainHandItem().is(Items.GLOWSTONE) == finishPosition
							|| finishPosition && mc.player.getOffhandItem().is(Items.GLOWSTONE)) return false;
					BlockHitResult hit = new BlockHitResult(Vec3.atCenterOf(pos), Direction.UP, pos, false);
					InteractionResult result = mc.gameMode.useItemOn(mc.player, InteractionHand.MAIN_HAND, hit);
					if (result.consumesAction()) {
						if (swing.getValue()) mc.player.swing(InteractionHand.MAIN_HAND);
						timer = nextDelay;
						if (finishPosition) activePos = null;
					}
					return result.consumesAction();
				});
	}

	private float[] rotationsTo(Vec3 point) {
		Vec3 delta = point.subtract(mc.player.getEyePosition());
		double horizontal = Math.hypot(delta.x, delta.z);
		return new float[] {
				mc.player.getYRot() + Mth.wrapDegrees((float) Math.toDegrees(Math.atan2(delta.z, delta.x)) - 90.0F - mc.player.getYRot()),
				mc.player.getXRot() + Mth.wrapDegrees((float) -Math.toDegrees(Math.atan2(delta.y, horizontal)) - mc.player.getXRot())
		};
	}

	private int findHotbar(Item item) {
		for (int slot = 0; slot < 9; slot++) {
			ItemStack stack = mc.player.getInventory().getItem(slot);
			if (!stack.isEmpty() && stack.is(item)) return slot;
		}
		return -1;
	}

	private int findDetonatorSlot() {
		int selected = mc.player.getInventory().getSelectedSlot();
		Item selectedItem = mc.player.getInventory().getItem(selected).getItem();
		if (selectedItem != Items.GLOWSTONE && selectedItem != Items.RESPAWN_ANCHOR) return selected;
		for (int slot = 0; slot < 9; slot++) {
			Item item = mc.player.getInventory().getItem(slot).getItem();
			if (item != Items.GLOWSTONE && item != Items.RESPAWN_ANCHOR) return slot;
		}
		return -1;
	}

	@Override
	public void resetWorldState() {
		if (Argon.INSTANCE != null && Argon.INSTANCE.getActionCoordinator() != null) {
			Argon.INSTANCE.getActionCoordinator().release(this, ActionType.ROTATION);
			Argon.INSTANCE.getActionCoordinator().release(this, ActionType.HOTBAR);
			Argon.INSTANCE.getActionCoordinator().release(this, ActionType.USE);
		}
		activePos = null;
		target = null;
		timer = 0;
	}

	public enum Priority { DAMAGE, BALANCED }
}
