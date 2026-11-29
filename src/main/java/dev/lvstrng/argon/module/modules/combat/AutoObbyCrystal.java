package dev.lvstrng.argon.module.modules.combat;

import dev.lvstrng.argon.event.events.TickListener;
import dev.lvstrng.argon.module.Category;
import dev.lvstrng.argon.module.Module;
import dev.lvstrng.argon.module.WorldStateResettable;
import dev.lvstrng.argon.module.setting.BooleanSetting;
import dev.lvstrng.argon.module.setting.ModeSetting;
import dev.lvstrng.argon.module.setting.NumberSetting;
import dev.lvstrng.argon.utils.CrystalUtils;
import dev.lvstrng.argon.utils.DamageUtils;
import dev.lvstrng.argon.utils.EncryptedString;
import dev.lvstrng.argon.utils.HotbarTransaction;
import dev.lvstrng.argon.utils.PlacementUtils;
import dev.lvstrng.argon.utils.WorldUtils;
import dev.lvstrng.argon.utils.combat.PositionPrediction;
import java.util.Comparator;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.protocol.game.ServerboundMovePlayerPacket;
import net.minecraft.util.Mth;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.boss.enderdragon.EndCrystal;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;

/** Places an obsidian base before placing and breaking a damage-qualified crystal. */
public final class AutoObbyCrystal extends Module implements TickListener, WorldStateResettable {
	private final NumberSetting targetRange = new NumberSetting("Target Range", 2, 12, 8, 0.25);
	private final NumberSetting actionRange = new NumberSetting("Action Range", 2, 6, 4.5, 0.25);
	private final NumberSetting minimumDamage = new NumberSetting("Minimum Damage", 0, 36, 6, 0.5);
	private final NumberSetting maximumSelfDamage = new NumberSetting("Maximum Self Damage", 0, 36, 8, 0.5);
	private final BooleanSetting antiSuicide = new BooleanSetting("Anti Suicide", true);
	private final BooleanSetting predictMovement = new BooleanSetting("Predict Movement", true);
	private final NumberSetting predictionTicks = new NumberSetting("Prediction Ticks", 0, 5, 1, 1)
			.visibleWhen(predictMovement::getValue);
	private final ModeSetting<Priority> priority = new ModeSetting<>("Priority", Priority.DAMAGE, Priority.class);
	private final BooleanSetting useExistingBases = new BooleanSetting("Use Existing Bases", true);
	private final BooleanSetting rotate = new BooleanSetting("Rotate", true);
	private final BooleanSetting swing = new BooleanSetting("Swing", true);
	private final BooleanSetting switchBack = new BooleanSetting("Switch Back", true);
	private final NumberSetting supportDelay = new NumberSetting("Support Delay", 0, 20, 1, 1);
	private final NumberSetting crystalDelay = new NumberSetting("Crystal Delay", 0, 20, 1, 1);
	private final NumberSetting breakDelay = new NumberSetting("Break Delay", 0, 20, 1, 1);

	private BlockPos activeBase;
	private Player target;
	private int timer;

	public AutoObbyCrystal() {
		super(EncryptedString.of("Auto Obby Crystal"),
				EncryptedString.of("Builds an obsidian base and crystals a safe damage position"), -1,
				Category.COMBAT);
		addSettings(targetRange, actionRange, minimumDamage, maximumSelfDamage, antiSuicide,
				predictMovement, predictionTicks, priority, useExistingBases, rotate, swing,
				switchBack, supportDelay, crystalDelay, breakDelay);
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
		if (mc.player == null || mc.level == null || mc.gameMode == null || mc.gui.screen() != null || AutoGap.pausesDirectCombat()
				|| mc.player.isDeadOrDying()) {
			resetWorldState();
			return;
		}
		if (timer > 0) {
			timer--;
			return;
		}

		target = selectTarget();
		if (target == null) {
			activeBase = null;
			return;
		}
		if (!isCandidateStillValid(activeBase, target)) activeBase = selectPosition(target);
		if (activeBase == null) return;

		BlockState state = mc.level.getBlockState(activeBase);
		if (state.isAir()) {
			int obsidianSlot = findHotbar(Items.OBSIDIAN);
			PlacementUtils.PlacementTarget placement = PlacementUtils.findSupport(activeBase);
			if (obsidianSlot < 0 || placement == null) {
				activeBase = null;
				return;
			}
			float[] rotations = PlacementUtils.rotations(placement);
			if (PlacementUtils.place(placement, obsidianSlot,
					rotate.getValue() ? rotations[0] : mc.player.getYRot(),
					rotate.getValue() ? rotations[1] : mc.player.getXRot())) timer = supportDelay.getValueInt();
			return;
		}

		if (!state.is(Blocks.OBSIDIAN) && !state.is(Blocks.BEDROCK)) {
			activeBase = null;
			return;
		}

		EndCrystal crystal = crystalAt(activeBase);
		if (crystal != null) {
			if (damageSafe(crystal.position(), target) && WorldUtils.hitEntity(crystal, swing.getValue())) {
				timer = breakDelay.getValueInt();
				activeBase = null;
			}
			return;
		}

		if (!CrystalUtils.canPlaceCrystalServer(activeBase)) {
			activeBase = null;
			return;
		}
		int crystalSlot = findHotbar(Items.END_CRYSTAL);
		if (crystalSlot < 0) return;
		if (placeCrystal(activeBase, crystalSlot)) timer = crystalDelay.getValueInt();
	}

	private Player selectTarget() {
		return mc.level.players().stream()
				.filter(WorldUtils::isValidCombatAttackTarget)
				.filter(player -> player.distanceTo(mc.player) <= targetRange.getValue())
				.min(Comparator.comparingDouble(player -> player.distanceToSqr(mc.player)))
				.orElse(null);
	}

	private BlockPos selectPosition(Player player) {
		Vec3 predicted = predictedPosition(player);
		AABB predictedBox = player.getBoundingBox().move(predicted.subtract(player.position()));
		BlockPos center = BlockPos.containing(predicted);
		Candidate best = null;
		for (int y = -1; y <= 1; y++) for (int x = -2; x <= 2; x++) for (int z = -2; z <= 2; z++) {
			BlockPos base = center.offset(x, y, z);
			Candidate candidate = evaluate(base, player, predicted, predictedBox);
			if (candidate == null || (best != null && candidate.score <= best.score)) continue;
			best = candidate;
		}
		return best == null ? null : best.pos;
	}

	private Candidate evaluate(BlockPos base, Player player, Vec3 predicted, AABB predictedBox) {
		if (mc.player.getEyePosition().distanceTo(Vec3.atCenterOf(base)) > actionRange.getValue()) return null;
		BlockState state = mc.level.getBlockState(base);
		boolean existing = state.is(Blocks.OBSIDIAN) || state.is(Blocks.BEDROCK);
		if (existing) {
			if (!useExistingBases.getValue() && !base.equals(activeBase)) return null;
		} else if (!state.isAir() || PlacementUtils.findSupport(base) == null
				|| !mc.level.getEntities((Entity) null, new AABB(base), Entity::isAlive).isEmpty()) return null;

		if (crystalAt(base) == null) {
			BlockPos above = base.above();
			if (!mc.level.isEmptyBlock(above)
					|| !mc.level.getEntities((Entity) null,
					new AABB(above.getX(), above.getY(), above.getZ(),
							above.getX() + 1, above.getY() + 2, above.getZ() + 1), Entity::isAlive).isEmpty()) return null;
		}

		Vec3 explosion = crystalPosition(base);
		float targetDamage = DamageUtils.crystalDamage(player, predicted, predictedBox,
				explosion, DamageUtils.HIT_FACTORY);
		float selfDamage = DamageUtils.crystalDamage(mc.player, mc.player.position(),
				mc.player.getBoundingBox(), explosion, DamageUtils.HIT_FACTORY);
		if (targetDamage < minimumDamage.getValueFloat() || selfDamage > maximumSelfDamage.getValueFloat()) return null;
		if (antiSuicide.getValue() && selfDamage >= mc.player.getHealth() + mc.player.getAbsorptionAmount()) return null;
		double score = priority.isMode(Priority.DAMAGE) ? targetDamage : targetDamage - selfDamage * 0.75D;
		return new Candidate(base.immutable(), score);
	}

	private boolean isCandidateStillValid(BlockPos base, Player player) {
		if (base == null || player == null || !WorldUtils.isValidCombatAttackTarget(player)) return false;
		Vec3 predicted = predictedPosition(player);
		AABB predictedBox = player.getBoundingBox().move(predicted.subtract(player.position()));
		return evaluate(base, player, predicted, predictedBox) != null;
	}

	private boolean damageSafe(Vec3 explosion, Player player) {
		Vec3 predicted = predictedPosition(player);
		AABB box = player.getBoundingBox().move(predicted.subtract(player.position()));
		float targetDamage = DamageUtils.crystalDamage(player, predicted, box, explosion, DamageUtils.HIT_FACTORY);
		float selfDamage = DamageUtils.crystalDamage(mc.player, mc.player.position(),
				mc.player.getBoundingBox(), explosion, DamageUtils.HIT_FACTORY);
		return targetDamage >= minimumDamage.getValueFloat()
				&& selfDamage <= maximumSelfDamage.getValueFloat()
				&& (!antiSuicide.getValue()
				|| selfDamage < mc.player.getHealth() + mc.player.getAbsorptionAmount());
	}

	private boolean placeCrystal(BlockPos base, int slot) {
		try (HotbarTransaction transaction = HotbarTransaction.select(slot, switchBack.getValue())) {
			if (!transaction.isValid()) return false;
			if (rotate.getValue()) sendRotation(Vec3.atCenterOf(base));
			BlockHitResult hit = new BlockHitResult(Vec3.atCenterOf(base).add(0, 0.5, 0),
					Direction.UP, base, false);
			InteractionResult result = mc.gameMode.useItemOn(mc.player, InteractionHand.MAIN_HAND, hit);
			if (result.consumesAction() && swing.getValue()) mc.player.swing(InteractionHand.MAIN_HAND);
			return result.consumesAction();
		}
	}

	private void sendRotation(Vec3 point) {
		Vec3 delta = point.subtract(mc.player.getEyePosition());
		double horizontal = Math.hypot(delta.x, delta.z);
		float yaw = mc.player.getYRot() + Mth.wrapDegrees(
				(float) Math.toDegrees(Math.atan2(delta.z, delta.x)) - 90.0F - mc.player.getYRot());
		float pitch = mc.player.getXRot() + Mth.wrapDegrees(
				(float) -Math.toDegrees(Math.atan2(delta.y, horizontal)) - mc.player.getXRot());
		mc.player.connection.send(new ServerboundMovePlayerPacket.Rot(yaw, pitch,
				mc.player.onGround(), mc.player.horizontalCollision));
	}

	private EndCrystal crystalAt(BlockPos base) {
		if (base == null || mc.level == null) return null;
		AABB area = new AABB(base.above()).inflate(0.25D, 1.0D, 0.25D);
		for (Entity entity : mc.level.getEntities((Entity) null, area, entity -> entity instanceof EndCrystal)) {
			if (entity instanceof EndCrystal crystal && crystal.isAlive() && crystal.blockPosition().equals(base.above())) return crystal;
		}
		return null;
	}

	private Vec3 predictedPosition(Player player) {
		return predictMovement.getValue()
				? PositionPrediction.predict(player, predictionTicks.getValueInt(), true)
				: player.position();
	}

	private static Vec3 crystalPosition(BlockPos base) {
		return new Vec3(base.getX() + 0.5D, base.getY() + 1.0D, base.getZ() + 0.5D);
	}

	private int findHotbar(Item item) {
		for (int slot = 0; slot < 9; slot++) {
			ItemStack stack = mc.player.getInventory().getItem(slot);
			if (!stack.isEmpty() && stack.is(item)) return slot;
		}
		return -1;
	}

	@Override
	public void resetWorldState() {
		activeBase = null;
		target = null;
		timer = 0;
	}

	private record Candidate(BlockPos pos, double score) {}
	public enum Priority { DAMAGE, BALANCED }
}
