package dev.lvstrng.argon.module.modules.combat;

import dev.lvstrng.argon.Argon;
import dev.lvstrng.argon.event.events.TickListener;
import dev.lvstrng.argon.event.events.MouseMoveListener;
import dev.lvstrng.argon.utils.action.ActionType;
import dev.lvstrng.argon.module.Category;
import dev.lvstrng.argon.module.Module;
import dev.lvstrng.argon.module.WorldStateResettable;
import dev.lvstrng.argon.module.setting.BooleanSetting;
import dev.lvstrng.argon.module.setting.ModeSetting;
import dev.lvstrng.argon.module.setting.NumberSetting;
import dev.lvstrng.argon.utils.EncryptedString;
import dev.lvstrng.argon.utils.RotationUtils;
import dev.lvstrng.argon.utils.WorldUtils;
import dev.lvstrng.argon.utils.combat.PositionPrediction;
import dev.lvstrng.argon.utils.rotation.Rotation;
import dev.lvstrng.argon.utils.action.ActionLifetime;
import dev.lvstrng.argon.utils.action.ActionPriorities;
import java.util.Comparator;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.monster.Monster;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

/** Cooldown-aware modern aura using Ghostor's authoritative target filter. */
public final class KillAura extends Module implements TickListener, MouseMoveListener, WorldStateResettable {
	private final NumberSetting range = new NumberSetting("Range", 1.0, 6.0, 4.2, 0.1);
	private final NumberSetting fov = new NumberSetting("FOV", 10, 360, 180, 5);
	private final ModeSetting<TargetType> targets = new ModeSetting<>("Targets", TargetType.PLAYERS, TargetType.class);
	private final ModeSetting<TargetPriority> priority = new ModeSetting<>("Target Priority", TargetPriority.DISTANCE,
			TargetPriority.class);
	private final ModeSetting<RotationMode> rotation = new ModeSetting<>("Rotation", RotationMode.SILENT,
			RotationMode.class);
	private final BooleanSetting visibility = new BooleanSetting("Visibility", true);
	private final BooleanSetting weaponOnly = new BooleanSetting("Weapon Only", true);
	private final BooleanSetting stickyTarget = new BooleanSetting("Single Target", true);
	private final BooleanSetting swing = new BooleanSetting("Swing", true);
	private final NumberSetting minimumCooldown = new NumberSetting("Minimum Cooldown", 0.1, 1.0, 0.9, 0.05);
	private final BooleanSetting prediction = new BooleanSetting("Target Prediction", true);
	private final NumberSetting predictionTicks = new NumberSetting("Prediction Ticks", 0, 5, 1, 1)
			.visibleWhen(prediction::getValue);

	private LivingEntity target;
	private int manualLookUntil;

	public KillAura() {
		super(EncryptedString.of("Kill Aura"),
				EncryptedString.of("Attacks valid nearby targets using modern attack cooldowns"), -1,
				Category.COMBAT);
		addSettings(range, fov, targets, priority, rotation, visibility, weaponOnly,
				stickyTarget, swing, minimumCooldown, prediction, predictionTicks);
	}

	@Override
	public void onEnable() {
		eventManager.add(TickListener.class, this);
		eventManager.add(MouseMoveListener.class, this);
	}

	@Override
	public void onDisable() {
		eventManager.remove(TickListener.class, this);
		eventManager.remove(MouseMoveListener.class, this);
		target = null;
	}

	@Override
	public void onTick() {
		if (mc.player == null || mc.level == null || mc.gameMode == null || mc.gui.screen() != null
				|| mc.player.isSpectator() || !mc.player.isAlive()) {
			target = null;
			return;
		}
		if (weaponOnly.getValue() && !WorldUtils.isWeapon(mc.player.getMainHandItem())) {
			target = null;
			return;
		}
		if (!stickyTarget.getValue() || !valid(target)) target = selectTarget();
		if (target == null) return;

		Vec3 predicted = prediction.getValue()
				? PositionPrediction.predict(target, predictionTicks.getValueInt(), true)
				: target.position();
		AABB predictedBox = target.getBoundingBox().move(predicted.subtract(target.position()));
		Vec3 aim = predictedBox.getCenter();
		Rotation desired = rotationTo(aim);

		boolean requiresRotation = !rotation.isMode(KillAura.RotationMode.NONE);
		if (rotation.isMode(KillAura.RotationMode.VISIBLE)) {
			if (mc.player.tickCount < manualLookUntil) return;
			Rotation view = new Rotation(mc.player.getYRot(), mc.player.getXRot());
			Rotation next = RotationUtils.getSmoothRotation(view, desired, 0.35D);
			Argon.INSTANCE.getActionCoordinator().requestRotation(this, next,
					dev.lvstrng.argon.utils.action.ActionCoordinator.RotationMode.VISIBLE,
					ActionPriorities.AUTOMATIC_COMBAT,
					ActionLifetime.CURRENT_TICK, 1, "KillAura visible aim");
		} else if (rotation.isMode(KillAura.RotationMode.SILENT)) {
			Argon.INSTANCE.getActionCoordinator().requestRotation(this, desired,
					dev.lvstrng.argon.utils.action.ActionCoordinator.RotationMode.SILENT,
					ActionPriorities.AUTOMATIC_COMBAT,
					ActionLifetime.CURRENT_TICK, 1, "KillAura silent aim");
			if (RotationUtils.getTotalDiff(Argon.INSTANCE.rotatorManager.getServerRotation(), desired) > 8.0D) return;
		}

		if (mc.player.getAttackStrengthScale(0.0F) < minimumCooldown.getValueFloat()) return;
		LivingEntity requestedTarget = target;
		Argon.INSTANCE.getActionCoordinator().requestAttack(this, requestedTarget,
				ActionPriorities.AUTOMATIC_COMBAT, "KillAura cooldown attack",
				requiresRotation, false,
				() -> requestedTarget == target && valid(requestedTarget)
						&& (!weaponOnly.getValue() || WorldUtils.isWeapon(mc.player.getMainHandItem()))
						&& (!rotation.isMode(RotationMode.VISIBLE)
							|| WorldUtils.getHitResult(mc.player.entityInteractionRange()) instanceof net.minecraft.world.phys.EntityHitResult hit
							&& hit.getEntity() == requestedTarget)
						&& mc.player.getAttackStrengthScale(0.0F) >= minimumCooldown.getValueFloat(),
				() -> {
					WorldUtils.hitEntity(requestedTarget, swing.getValue());
					if (!stickyTarget.getValue()) target = null;
				});
	}

	private LivingEntity selectTarget() {
		Comparator<LivingEntity> comparator = switch (priority.getMode()) {
			case DISTANCE -> Comparator.comparingDouble(this::distanceToBox);
			case CROSSHAIR -> Comparator.comparingDouble(this::angleTo);
			case HEALTH -> Comparator.comparingDouble(entity -> entity.getHealth() + entity.getAbsorptionAmount());
			case ARMOR -> Comparator.comparingDouble(entity -> entity.getAttributeValue(Attributes.ARMOR));
		};
		LivingEntity best = null;
		for (net.minecraft.world.entity.Entity entity : mc.level.entitiesForRendering()) {
			if (!(entity instanceof LivingEntity living) || !valid(living)) continue;
			if (best == null || comparator.compare(living, best) < 0) best = living;
		}
		return best;
	}

	private boolean valid(LivingEntity entity) {
		if (mc.level == null || mc.player == null || entity == null || entity.level() != mc.level || entity == mc.player || !entity.isAlive() || entity.isRemoved()) return false;
		if (entity instanceof Player player) {
			if (!WorldUtils.isValidCombatAttackTarget(player)) return false;
			if (targets.isMode(TargetType.HOSTILE)) return false;
		} else {
			if (targets.isMode(TargetType.PLAYERS)) return false;
			if (targets.isMode(TargetType.HOSTILE) && !(entity instanceof Monster)) return false;
		}
		if (distanceToBox(entity) > range.getValue()) return false;
		if (visibility.getValue() && !mc.player.hasLineOfSight(entity)) return false;
		return fov.getValue() >= 360.0D || angleTo(entity) <= fov.getValue() * 0.5D;
	}

	private double distanceToBox(LivingEntity entity) {
		Vec3 eyes = mc.player.getEyePosition();
		AABB box = entity.getBoundingBox();
		double x = Mth.clamp(eyes.x, box.minX, box.maxX);
		double y = Mth.clamp(eyes.y, box.minY, box.maxY);
		double z = Mth.clamp(eyes.z, box.minZ, box.maxZ);
		return eyes.distanceTo(new Vec3(x, y, z));
	}

	private double angleTo(LivingEntity entity) {
		Vec3 point = entity.getBoundingBox().getCenter();
		Rotation direction = rotationTo(point);
		double yaw = Mth.wrapDegrees(direction.yaw() - mc.player.getYRot());
		double pitch = Mth.wrapDegrees(direction.pitch() - mc.player.getXRot());
		return Math.hypot(yaw, pitch);
	}

	private Rotation rotationTo(Vec3 point) {
		Vec3 delta = point.subtract(mc.player.getEyePosition());
		double horizontal = Math.hypot(delta.x, delta.z);
		return new Rotation(Mth.wrapDegrees(Math.toDegrees(Math.atan2(delta.z, delta.x)) - 90.0D),
				Mth.wrapDegrees(-Math.toDegrees(Math.atan2(delta.y, horizontal))));
	}

	@Override
	public void onMouseMove(MouseMoveEvent event) {
		if (mc.player == null || !rotation.isMode(RotationMode.VISIBLE)) return;
		manualLookUntil = mc.player.tickCount + 2;
		Argon.INSTANCE.getActionCoordinator().release(this, ActionType.ROTATION);
	}

	@Override
	public void resetWorldState() {
		manualLookUntil = 0;
		target = null;
	}

	public LivingEntity getTarget() {
		return valid(target) ? target : null;
	}

	public enum TargetType { PLAYERS, HOSTILE, ALL_LIVING }
	public enum TargetPriority { DISTANCE, CROSSHAIR, HEALTH, ARMOR }
	public enum RotationMode { NONE, VISIBLE, SILENT }
}
