package dev.lvstrng.argon.module.modules.combat;

import dev.lvstrng.argon.event.events.TickListener;
import dev.lvstrng.argon.module.Category;
import dev.lvstrng.argon.module.Module;
import dev.lvstrng.argon.module.WorldStateResettable;
import dev.lvstrng.argon.module.setting.BooleanSetting;
import dev.lvstrng.argon.module.setting.NumberSetting;
import dev.lvstrng.argon.utils.EncryptedString;
import dev.lvstrng.argon.utils.HotbarTransaction;
import dev.lvstrng.argon.utils.PlacementUtils;
import dev.lvstrng.argon.utils.WorldUtils;
import dev.lvstrng.argon.utils.combat.AnchorCombatPlanner;
import dev.lvstrng.argon.utils.combat.AnchorCombatPlanner.Plan;
import dev.lvstrng.argon.utils.combat.AnchorCombatPlanner.Rules;
import dev.lvstrng.argon.utils.combat.PearlPathPredictor;
import dev.lvstrng.argon.utils.combat.PearlPathPredictor.Prediction;
import java.util.UUID;
import java.util.HashSet;
import java.util.Set;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.protocol.game.ServerboundMovePlayerPacket;
import net.minecraft.util.Mth;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.attribute.EnvironmentAttributes;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.entity.projectile.throwableitemprojectile.ThrownEnderpearl;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.RespawnAnchorBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;

/** Prepares a damage-qualified anchor at an enemy pearl's predicted arrival point. */
public final class AnchorPearlCatch extends Module implements TickListener, WorldStateResettable {
	private final NumberSetting pearlRange = new NumberSetting("Pearl Range", 8, 128, 64, 4);
	private final NumberSetting actionRange = new NumberSetting("Action Range", 2, 6, 4.5, 0.25);
	private final NumberSetting minimumDamage = new NumberSetting("Minimum Damage", 0, 36, 6, 0.5);
	private final NumberSetting maximumSelfDamage = new NumberSetting("Maximum Self Damage", 0, 36, 8, 0.5);
	private final BooleanSetting antiSuicide = new BooleanSetting("Anti Suicide", true);
	private final BooleanSetting useExistingAnchors = new BooleanSetting("Use Existing Anchors", true);
	private final NumberSetting triggerTicks = new NumberSetting("Trigger Before Landing", 0, 10, 2, 1);
	private final NumberSetting sequenceTimeout = new NumberSetting("Sequence Timeout", 20, 200, 100, 5);
	private final BooleanSetting rotate = new BooleanSetting("Rotate", true);
	private final BooleanSetting swing = new BooleanSetting("Swing", true);
	private final BooleanSetting switchBack = new BooleanSetting("Switch Back", true);
	private final NumberSetting actionDelay = new NumberSetting("Action Delay", 0, 10, 1, 1);

	private Stage stage = Stage.SEARCH;
	private int pearlId = -1;
	private UUID ownerId;
	private Player target;
	private Vec3 landing;
	private BlockPos anchorPos;
	private int ticksToImpact = Integer.MAX_VALUE;
	private int timer;
	private int age;
	private final Set<Integer> processedPearls = new HashSet<>();

	public AnchorPearlCatch() {
		super(EncryptedString.of("Anchor Pearl Catch"),
				EncryptedString.of("Prepares an anchor where an enemy pearl is predicted to land"), -1,
				Category.COMBAT);
		addSettings(pearlRange, actionRange, minimumDamage, maximumSelfDamage, antiSuicide,
				useExistingAnchors, triggerTicks, sequenceTimeout, rotate, swing, switchBack, actionDelay);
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
			resetWorldState();
			return;
		}
		if (stage == Stage.SEARCH) {
			acquirePearl();
			return;
		}
		if (++age > sequenceTimeout.getValueInt()) {
			clearSequence();
			return;
		}
		if (!refreshTrackedPearl()) {
			clearSequence();
			return;
		}
		if (timer > 0) {
			timer--;
			return;
		}

		if (anchorPos == null) anchorPos = selectAnchorPosition();
		if (anchorPos == null) return;
		BlockState state = mc.level.getBlockState(anchorPos);
		if (state.isAir()) {
			stage = Stage.PREPARE;
			int slot = findHotbar(Items.RESPAWN_ANCHOR);
			PlacementUtils.PlacementTarget placement = PlacementUtils.findSupport(anchorPos);
			if (slot < 0 || placement == null) return;
			float[] rotations = PlacementUtils.rotations(placement);
			if (PlacementUtils.place(placement, slot,
					rotate.getValue() ? rotations[0] : mc.player.getYRot(),
					rotate.getValue() ? rotations[1] : mc.player.getXRot())) timer = actionDelay.getValueInt();
			return;
		}
		if (!state.is(Blocks.RESPAWN_ANCHOR)) {
			anchorPos = null;
			return;
		}

		int charges = state.getValue(RespawnAnchorBlock.CHARGE);
		if (charges <= 0) {
			stage = Stage.PREPARE;
			int glowstone = findHotbar(Items.GLOWSTONE);
			if (glowstone >= 0 && interact(anchorPos, glowstone)) timer = actionDelay.getValueInt();
			return;
		}

		stage = Stage.ARMED;
		if (!shouldTrigger() || mc.player.getOffhandItem().is(Items.GLOWSTONE)) return;
		Vec3 arrival = landing;
		AABB box = target.getBoundingBox().move(arrival.subtract(target.position()));
		if (AnchorCombatPlanner.evaluate(target, arrival, box, anchorPos, rules(true)) == null) {
			clearSequence();
			return;
		}
		int detonator = findDetonatorSlot();
		if (detonator >= 0 && interact(anchorPos, detonator)) clearSequence();
	}

	private boolean ready() {
		return mc.player != null && mc.level != null && mc.gameMode != null
				&& mc.gui.screen() == null && !mc.player.isDeadOrDying() && !AutoGap.pausesDirectCombat()
				&& !Boolean.TRUE.equals(mc.level.environmentAttributes()
				.getDimensionValue(EnvironmentAttributes.RESPAWN_ANCHOR_WORKS));
	}

	private void acquirePearl() {
		double maximumDistance = pearlRange.getValue() * pearlRange.getValue();
		ThrownEnderpearl pearl = null;
		Prediction selectedPrediction = null;
		double nearest = Double.MAX_VALUE;
		Set<Integer> currentPearls = new HashSet<>();
		for (Entity entity : mc.level.entitiesForRendering()) {
			if (!(entity instanceof ThrownEnderpearl candidate) || !candidate.isAlive()
					|| !(candidate.getOwner() instanceof Player player)
					|| !WorldUtils.isValidCombatAttackTarget(player)) continue;
			currentPearls.add(candidate.getId());
			if (processedPearls.contains(candidate.getId())) continue;
			double distance = candidate.distanceToSqr(mc.player);
			if (distance > maximumDistance || distance >= nearest) continue;
			Prediction prediction = PearlPathPredictor.predict(candidate, 300);
			if (prediction == null || prediction.landingPosition() == null) continue;
			pearl = candidate;
			selectedPrediction = prediction;
			nearest = distance;
		}
		processedPearls.retainAll(currentPearls);
		if (pearl == null || !(pearl.getOwner() instanceof Player owner)) return;
		Prediction prediction = selectedPrediction;
		if (prediction == null || prediction.landingPosition() == null) return;
		pearlId = pearl.getId();
		processedPearls.add(pearlId);
		ownerId = owner.getUUID();
		target = owner;
		landing = prediction.landingPosition();
		ticksToImpact = prediction.ticksToImpact();
		stage = Stage.PREPARE;
		age = 0;

	}

	private boolean refreshTrackedPearl() {
		if (ownerId == null) return false;
		target = mc.level.getPlayerByUUID(ownerId);
		if (target == null || !WorldUtils.isValidCombatAttackTarget(target)) return false;
		Entity entity = mc.level.getEntity(pearlId);
		if (entity instanceof ThrownEnderpearl pearl && pearl.isAlive()) {
			if (pearl.getOwner() != target) return false;
			Prediction prediction = PearlPathPredictor.predict(pearl, 300);
			if (prediction == null || prediction.landingPosition() == null) return false;
			Vec3 updatedLanding = prediction.landingPosition();
			if (landing == null || landing.distanceToSqr(updatedLanding) > 1.0D) anchorPos = null;
			landing = updatedLanding;
			ticksToImpact = prediction.ticksToImpact();

			return mc.player.distanceToSqr(landing) <= pearlRange.getValue() * pearlRange.getValue();
		}
		// An unloaded pearl does not confirm an arrival.
		return false;
	}

	private BlockPos selectAnchorPosition() {
		if (target == null || landing == null) return null;
		AABB predictedBox = target.getBoundingBox().move(landing.subtract(target.position()));
		Plan plan = AnchorCombatPlanner.findBest(target, landing, predictedBox,
				BlockPos.containing(landing), 2, -1, 1, rules(useExistingAnchors.getValue()));
		return plan == null ? null : plan.pos();
	}

	private Rules rules(boolean includeExisting) {
		return new Rules(actionRange.getValue(), minimumDamage.getValueFloat(),
				maximumSelfDamage.getValueFloat(), antiSuicide.getValue(),
				includeExisting, 0.75D, 1.0D);
	}

	private boolean shouldTrigger() {
		return target != null && landing != null && ticksToImpact <= triggerTicks.getValueInt();
	}

	private boolean interact(BlockPos pos, int slot) {
		try (HotbarTransaction transaction = HotbarTransaction.select(slot, switchBack.getValue())) {
			if (!transaction.isValid()) return false;
			if (rotate.getValue()) sendRotation(Vec3.atCenterOf(pos));
			BlockHitResult hit = new BlockHitResult(Vec3.atCenterOf(pos), Direction.UP, pos, false);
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

	private int findHotbar(Item item) {
		for (int slot = 0; slot < 9; slot++) {
			ItemStack stack = mc.player.getInventory().getItem(slot);
			if (!stack.isEmpty() && stack.is(item)) return slot;
		}
		return -1;
	}

	private int findDetonatorSlot() {
		int selected = mc.player.getInventory().getSelectedSlot();
		Item item = mc.player.getInventory().getItem(selected).getItem();
		if (item != Items.GLOWSTONE && item != Items.RESPAWN_ANCHOR) return selected;
		for (int slot = 0; slot < 9; slot++) {
			item = mc.player.getInventory().getItem(slot).getItem();
			if (item != Items.GLOWSTONE && item != Items.RESPAWN_ANCHOR) return slot;
		}
		return -1;
	}

	@Override
	public void resetWorldState() {
		processedPearls.clear();
		clearSequence();
	}

	private void clearSequence() {
		stage = Stage.SEARCH;
		pearlId = -1;
		ownerId = null;
		target = null;
		landing = null;
		anchorPos = null;
		ticksToImpact = Integer.MAX_VALUE;
		timer = 0;
		age = 0;

	}

	private enum Stage { SEARCH, PREPARE, ARMED }
}
