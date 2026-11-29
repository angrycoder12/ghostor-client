package dev.lvstrng.argon.module.modules.combat;

import dev.lvstrng.argon.Argon;
import dev.lvstrng.argon.event.events.ItemUseListener;
import dev.lvstrng.argon.event.events.TickListener;
import dev.lvstrng.argon.module.Category;
import dev.lvstrng.argon.module.Module;
import dev.lvstrng.argon.module.WorldStateResettable;
import dev.lvstrng.argon.module.setting.BooleanSetting;
import dev.lvstrng.argon.module.setting.KeybindSetting;
import dev.lvstrng.argon.module.setting.ModeSetting;
import dev.lvstrng.argon.module.setting.NumberSetting;
import dev.lvstrng.argon.utils.*;
import dev.lvstrng.argon.utils.combat.PositionPrediction;
import dev.lvstrng.argon.utils.action.ActionLifetime;
import dev.lvstrng.argon.utils.action.ActionCoordinator;
import dev.lvstrng.argon.utils.rotation.Rotation;
import dev.lvstrng.argon.utils.action.ActionPriorities;
import dev.lvstrng.argon.utils.action.ActionType;
import java.util.Comparator;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.protocol.game.ServerboundMovePlayerPacket;
import net.minecraft.core.particles.BlockParticleOption;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.util.Mth;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.boss.enderdragon.EndCrystal;
import net.minecraft.world.entity.monster.cubemob.Slime;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.EntityHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.lwjgl.glfw.GLFW;

public final class AutoCrystal extends Module implements TickListener, ItemUseListener, WorldStateResettable {
	private final KeybindSetting activateKey = new KeybindSetting(EncryptedString.of("Activate Key"), GLFW.GLFW_MOUSE_BUTTON_RIGHT, false)
			.setDescription(EncryptedString.of("Key that does the crystalling"));

	private final NumberSetting placeDelay = new NumberSetting(EncryptedString.of("Place Delay"), 0, 20, 0, 1);
	private final NumberSetting breakDelay = new NumberSetting(EncryptedString.of("Break Delay"), 0, 20, 0, 1);

	private final NumberSetting placeChance = new NumberSetting(EncryptedString.of("Place Chance"), 0, 100, 100, 1)
			.setDescription(EncryptedString.of("Randomization"));
	private final NumberSetting breakChance = new NumberSetting(EncryptedString.of("Break Chance"), 0, 100, 100, 1)
			.setDescription(EncryptedString.of("Randomization"));

	private final BooleanSetting stopOnKill = new BooleanSetting(EncryptedString.of("Stop on Kill"), false)
			.setDescription(EncryptedString.of("Won't crystal if a dead player is nearby"));
	private final BooleanSetting fakePunch = new BooleanSetting(EncryptedString.of("Fake Punch"), false)
			.setDescription(EncryptedString.of("Will hit every entity and block if you miss a hitcrystal"));
	private final BooleanSetting damageTick = new BooleanSetting(EncryptedString.of("Damage Tick"), false)
			.setDescription(EncryptedString.of("Times your crystals for a perfect d-tap"));
	private final BooleanSetting antiWeakness = new BooleanSetting(EncryptedString.of("Anti-Weakness"), false)
			.setDescription(EncryptedString.of("Silently switches to a sword and then hits the crystal if you have weakness"));

	private final NumberSetting particleChance = new NumberSetting(EncryptedString.of("Particle Chance"), 0, 100, 20, 1)
			.setDescription(EncryptedString.of("Adds block breaking particles to make it seem more legit from your POV (Only works with fake punch)"));
	private final ModeSetting<OperationMode> operationMode = new ModeSetting<>(EncryptedString.of("Operation Mode"),
			OperationMode.Cursor, OperationMode.class);
	private final NumberSetting targetRange = new NumberSetting(EncryptedString.of("Target Range"), 2, 12, 8, 0.25)
			.visibleWhen(() -> operationMode.isMode(OperationMode.DamageAura));
	private final NumberSetting actionRange = new NumberSetting(EncryptedString.of("Action Range"), 2, 6, 4.5, 0.25)
			.visibleWhen(() -> operationMode.isMode(OperationMode.DamageAura));
	private final NumberSetting minimumDamage = new NumberSetting(EncryptedString.of("Minimum Damage"), 0, 36, 6, 0.5)
			.visibleWhen(() -> operationMode.isMode(OperationMode.DamageAura));
	private final NumberSetting maximumSelfDamage = new NumberSetting(EncryptedString.of("Maximum Self Damage"), 0, 36, 8, 0.5)
			.visibleWhen(() -> operationMode.isMode(OperationMode.DamageAura));
	private final BooleanSetting antiSuicideAura = new BooleanSetting(EncryptedString.of("Anti Suicide"), true)
			.visibleWhen(() -> operationMode.isMode(OperationMode.DamageAura));
	private final BooleanSetting predictTarget = new BooleanSetting(EncryptedString.of("Predict Target"), true)
			.visibleWhen(() -> operationMode.isMode(OperationMode.DamageAura));
	private final NumberSetting predictionTicks = new NumberSetting(EncryptedString.of("Prediction Ticks"), 0, 5, 1, 1)
			.visibleWhen(() -> operationMode.isMode(OperationMode.DamageAura) && predictTarget.getValue());
	private final BooleanSetting autoSwitchAura = new BooleanSetting(EncryptedString.of("Auto Switch"), true)
			.visibleWhen(() -> operationMode.isMode(OperationMode.DamageAura));
	private final BooleanSetting switchBackAura = new BooleanSetting(EncryptedString.of("Switch Back"), true)
			.visibleWhen(() -> operationMode.isMode(OperationMode.DamageAura) && autoSwitchAura.getValue());
	private final BooleanSetting rotateAura = new BooleanSetting(EncryptedString.of("Rotate"), true)
			.visibleWhen(() -> operationMode.isMode(OperationMode.DamageAura));

	private int placeClock;
	private int breakClock;
	public boolean crystalling;

	public AutoCrystal() {
		super(EncryptedString.of("Auto Crystal"),
				EncryptedString.of("Automatically crystals fast for you"),
				-1,
				Category.COMBAT);
		addSettings(activateKey, placeDelay, breakDelay, placeChance, breakChance, stopOnKill, fakePunch, damageTick, antiWeakness, particleChance,
				operationMode, targetRange, actionRange, minimumDamage, maximumSelfDamage, antiSuicideAura,
				predictTarget, predictionTicks, autoSwitchAura, switchBackAura, rotateAura);
	}

	@Override
	public void onEnable() {
		eventManager.add(TickListener.class, this);
		eventManager.add(ItemUseListener.class, this);

		placeClock = 0;
		breakClock = 0;
		crystalling = false;
		super.onEnable();
	}

	@Override
	public void onDisable() {
		eventManager.remove(TickListener.class, this);
		eventManager.remove(ItemUseListener.class, this);
		crystalling = false;
		super.onDisable();
	}

	@Override
	public void resetWorldState() {
		placeClock = 0;
		breakClock = 0;
		crystalling = false;
	}

	@Override
	public void onTick() {
		crystalling = false;
		if (mc.player == null || mc.level == null || mc.gameMode == null || mc.gui.screen() != null)
			return;

		boolean dontPlace = (placeClock != 0);
		boolean dontBreak = (breakClock != 0);

		if (stopOnKill.getValue() && WorldUtils.isDeadBodyNearby())
			return;

		int randomInt = MathUtils.randomInt(1, 100);

		if (dontPlace)
			placeClock--;

		if (dontBreak)
			breakClock--;

		if (mc.player.isUsingItem())
			return;

		if (damageTick.getValue() && damageTickCheck())
			return;

		if (operationMode.isMode(OperationMode.Cursor) && activateKey.getKey() != -1
				&& !KeyUtils.isKeyPressed(activateKey.getKey())) {
			placeClock = 0;
			breakClock = 0;
			crystalling = false;
			return;
		}

		if (operationMode.isMode(OperationMode.DamageAura)) {
			crystalling = damageAuraTick(dontPlace, dontBreak);
			return;
		}

		if (mc.player.getMainHandItem().getItem() != Items.END_CRYSTAL)
			return;
		crystalling = true;

		if (mc.hitResult instanceof BlockHitResult hit) {
			if (mc.hitResult.getType() == HitResult.Type.BLOCK) {

				if (!dontPlace && randomInt <= placeChance.getValueInt()) {
					if ((BlockUtils.isBlock(hit.getBlockPos(), Blocks.OBSIDIAN) || BlockUtils.isBlock(hit.getBlockPos(), Blocks.BEDROCK))
							&& CrystalUtils.canPlaceCrystalClientAssumeObsidian(hit.getBlockPos())) {

						int roll = randomInt;
						Argon.INSTANCE.getActionCoordinator().requestUse(this, InteractionHand.MAIN_HAND,
								ActionCoordinator.UseMode.SINGLE, ActionPriorities.IMMEDIATE_COMBAT,
								ActionLifetime.CURRENT_TICK, 1, "AutoCrystal cursor placement", false, false,
								() -> placeAtCursor(hit, roll));
					}
				}

				if (fakePunch.getValue()) {
					if (!dontBreak && randomInt <= breakChance.getValueInt()) {

						if (BlockUtils.isBlock(hit.getBlockPos(), Blocks.OBSIDIAN) || BlockUtils.isBlock(hit.getBlockPos(), Blocks.BEDROCK))
							return;

						mc.player.swing(InteractionHand.MAIN_HAND);
						breakClock = breakDelay.getValueInt();
					}

				}
			}

			if (mc.hitResult.getType() == HitResult.Type.MISS) {
				if (fakePunch.getValue()) {
					if (!dontBreak && randomInt <= breakChance.getValueInt()) {

						mc.player.swing(InteractionHand.MAIN_HAND);

						breakClock = breakDelay.getValueInt();
					}

				}
			}
		}

		randomInt = MathUtils.randomInt(1, 100);

		if (mc.hitResult instanceof EntityHitResult hit) {
			if (!dontBreak && randomInt <= breakChance.getValueInt()) {
				Entity entity = hit.getEntity();

				if (!(entity instanceof EndCrystal || entity instanceof Slime)) {
					if (fakePunch.getValue()) {
						mc.player.swing(InteractionHand.MAIN_HAND);
						breakClock = breakDelay.getValueInt();
					}
					return;
				}
				if (entity instanceof Player player && !WorldUtils.isValidCombatAttackTarget(player))
					return;

				requestCrystalAttack(entity, ActionPriorities.IMMEDIATE_COMBAT);
			}
		}
	}

	@Override
	public void onItemUse(ItemUseEvent event) {
		if (operationMode.isMode(OperationMode.Cursor) && mc.player != null && activateKey.getKey() != -1 && KeyUtils.isKeyPressed(activateKey.getKey())
				&& mc.player.getMainHandItem().getItem() == Items.END_CRYSTAL) {
			if ((mc.hitResult instanceof BlockHitResult h
					&& mc.hitResult.getType() == HitResult.Type.BLOCK
					&& (BlockUtils.isBlock(h.getBlockPos(), Blocks.OBSIDIAN) || BlockUtils.isBlock(h.getBlockPos(), Blocks.BEDROCK))
					&& CrystalUtils.canPlaceCrystalClientAssumeObsidian(h.getBlockPos()))) {
				event.cancel();
			}
		}
	}

	private boolean placeAtCursor(BlockHitResult hit, int roll) {
		if (!mc.player.getMainHandItem().is(Items.END_CRYSTAL) || !CrystalUtils.canPlaceCrystalServer(hit.getBlockPos())
				|| !WorldUtils.placeBlock(hit, true)) return false;

		if (fakePunch.getValue()) {
			if (roll <= particleChance.getValue()) {
				var state = mc.level.getBlockState(hit.getBlockPos());
				var center = hit.getLocation();
				for (int particle = 0; particle < 4; particle++) {
					double offsetX = (mc.level.getRandom().nextDouble() - 0.5D) * 0.35D;
					double offsetY = mc.level.getRandom().nextDouble() * 0.15D;
					double offsetZ = (mc.level.getRandom().nextDouble() - 0.5D) * 0.35D;
					mc.level.addParticle(new BlockParticleOption(ParticleTypes.BLOCK, state),
							center.x + offsetX, center.y + offsetY, center.z + offsetZ,
							offsetX * 0.08D, 0.025D, offsetZ * 0.08D);
				}
				if (hit.getDirection() == Direction.UP)
					mc.player.swing(InteractionHand.MAIN_HAND);
			}
		}

		placeClock = placeDelay.getValueInt();
		return true;
	}

	private boolean cantBreakCrystal() {
        assert mc.player != null;
        MobEffectInstance weakness = mc.player.getEffect(MobEffects.WEAKNESS);
		MobEffectInstance strength = mc.player.getEffect(MobEffects.STRENGTH);
		return (!(weakness == null || strength != null && strength.getAmplifier() > weakness.getAmplifier() || WorldUtils.isTool(mc.player.getMainHandItem())));
	}

	private boolean damageTickCheck() {
		return mc.level.players().stream()
				.filter(e -> e != mc.player)
				.filter(e -> e.distanceToSqr(mc.player) < 36)
				.filter(e -> e.getLastAttacker() == null)
				.filter(e -> !e.onGround())
				.anyMatch(e -> e.hurtTime >= 2)

				&& !(mc.player.getLastHurtMob() instanceof Player);
	}

	private boolean damageAuraTick(boolean dontPlace, boolean dontBreak) {
		Player target = mc.level.players().stream()
				.filter(WorldUtils::isValidCombatAttackTarget)
				.filter(player -> player.distanceTo(mc.player) <= targetRange.getValue())
				.min(Comparator.comparingDouble(player -> player.distanceToSqr(mc.player)))
				.orElse(null);
		if (target == null) return false;

		Vec3 predicted = predictTarget.getValue()
				? PositionPrediction.predict(target, predictionTicks.getValueInt(), true)
				: target.position();
		AABB predictedBox = target.getBoundingBox().move(predicted.subtract(target.position()));
		if (!dontBreak && MathUtils.randomInt(1, 100) <= breakChance.getValueInt()) {
			EndCrystal bestCrystal = null;
			double bestScore = Double.NEGATIVE_INFINITY;
			for (Entity entity : mc.level.entitiesForRendering()) {
				if (!(entity instanceof EndCrystal crystal) || !crystal.isAlive()
						|| crystal.distanceTo(mc.player) > actionRange.getValue()) continue;
				DamageScore score = score(target, predicted, predictedBox, crystal.position());
				if (score == null || score.score <= bestScore) continue;
				bestCrystal = crystal;
				bestScore = score.score;
			}
			if (bestCrystal != null) {
				requestCrystalAttack(bestCrystal, ActionPriorities.IMMEDIATE_COMBAT);
				return true;
			}
		}

		if (dontPlace || MathUtils.randomInt(1, 100) > placeChance.getValueInt()) return true;
		int crystalSlot = findCrystalSlot();
		if (crystalSlot < 0 || (!autoSwitchAura.getValue()
				&& mc.player.getInventory().getSelectedSlot() != crystalSlot)) return true;
		BlockPos center = BlockPos.containing(predicted);
		BlockPos bestBase = null;
		double bestScore = Double.NEGATIVE_INFINITY;
		for (int y = -2; y <= 2; y++) for (int x = -3; x <= 3; x++) for (int z = -3; z <= 3; z++) {
			BlockPos base = center.offset(x, y, z);
			if (mc.player.getEyePosition().distanceTo(Vec3.atCenterOf(base)) > actionRange.getValue()
					|| !CrystalUtils.canPlaceCrystalServer(base)) continue;
			Vec3 explosion = new Vec3(base.getX() + 0.5D, base.getY() + 1.0D, base.getZ() + 0.5D);
			DamageScore score = score(target, predicted, predictedBox, explosion);
			if (score == null || score.score <= bestScore) continue;
			bestScore = score.score;
			bestBase = base.immutable();
		}
		if (bestBase == null) return true;
		final BlockPos base = bestBase;
		var coordinator = Argon.INSTANCE.getActionCoordinator();
		coordinator.requestHotbar(this, crystalSlot, ActionPriorities.IMMEDIATE_COMBAT,
				ActionLifetime.CURRENT_TICK, 1, "AutoCrystal crystal slot", switchBackAura.getValue(), null);
		if (rotateAura.getValue()) coordinator.requestRotation(this, rotationTo(Vec3.atCenterOf(base)),
				ActionCoordinator.RotationMode.SILENT, ActionPriorities.IMMEDIATE_COMBAT,
				ActionLifetime.CURRENT_TICK, 1, "AutoCrystal placement");
		coordinator.requestUse(this, InteractionHand.MAIN_HAND, ActionCoordinator.UseMode.SINGLE,
				ActionPriorities.IMMEDIATE_COMBAT, ActionLifetime.CURRENT_TICK, 1, "AutoCrystal place",
				rotateAura.getValue(), true, () -> {
					if (!mc.player.getMainHandItem().is(Items.END_CRYSTAL) || !WorldUtils.isValidCombatAttackTarget(target)
							|| !CrystalUtils.canPlaceCrystalServer(base)
							|| score(target, target.position(), target.getBoundingBox(), Vec3.atBottomCenterOf(base.above())) == null) return false;
					var hit = new BlockHitResult(Vec3.atCenterOf(base).add(0, 0.5D, 0), Direction.UP, base, false);
					if (!WorldUtils.placeBlock(hit, true)) return false;
					placeClock = placeDelay.getValueInt();
					return true;
				});
		return true;
	}

	private DamageScore score(Player target, Vec3 targetPosition, AABB targetBox, Vec3 explosion) {
		float targetDamage = DamageUtils.crystalDamage(target, targetPosition, targetBox,
				explosion, DamageUtils.HIT_FACTORY);
		float selfDamage = DamageUtils.crystalDamage(mc.player, mc.player.position(),
				mc.player.getBoundingBox(), explosion, DamageUtils.HIT_FACTORY);
		if (targetDamage < minimumDamage.getValueFloat() || selfDamage > maximumSelfDamage.getValueFloat()) return null;
		if (antiSuicideAura.getValue()
				&& selfDamage >= mc.player.getHealth() + mc.player.getAbsorptionAmount()) return null;
		return new DamageScore(targetDamage - selfDamage * 0.65D);
	}

	private int findCrystalSlot() {
		if (mc.player.getMainHandItem().is(Items.END_CRYSTAL)) return mc.player.getInventory().getSelectedSlot();
		for (int slot = 0; slot < 9; slot++)
			if (mc.player.getInventory().getItem(slot).is(Items.END_CRYSTAL)) return slot;
		return -1;
	}

	private void requestCrystalAttack(Entity crystal, int priority) {
		boolean needsWeapon = antiWeakness.getValue() && cantBreakCrystal();
		if (needsWeapon) {
			int swordSlot = InventoryUtils.getSwordSlot();
			if (swordSlot < 0) return;
			Argon.INSTANCE.getActionCoordinator().requestHotbar(this, swordSlot, priority,
					ActionLifetime.TIMED, 2, "AutoCrystal anti-weakness sword");
		}
		Argon.INSTANCE.getActionCoordinator().requestAttack(this, crystal, priority,
				"AutoCrystal break crystal", false, needsWeapon,
				() -> crystal.isAlive() && !crystal.isRemoved()
						&& (operationMode.isMode(OperationMode.Cursor) || crystal.distanceTo(mc.player) <= actionRange.getValue()),
				() -> {
					if (!WorldUtils.hitEntity(crystal, true)) return;
					breakClock = breakDelay.getValueInt();
				});
	}

	private Rotation rotationTo(Vec3 point) {
		Vec3 delta = point.subtract(mc.player.getEyePosition());
		double horizontal = Math.hypot(delta.x, delta.z);
		float yaw = mc.player.getYRot() + Mth.wrapDegrees(
				(float) Math.toDegrees(Math.atan2(delta.z, delta.x)) - 90.0F - mc.player.getYRot());
		float pitch = mc.player.getXRot() + Mth.wrapDegrees(
				(float) -Math.toDegrees(Math.atan2(delta.y, horizontal)) - mc.player.getXRot());
		return new Rotation(yaw, pitch);
	}

	private record DamageScore(double score) {}
	public enum OperationMode { Cursor, DamageAura }
}
