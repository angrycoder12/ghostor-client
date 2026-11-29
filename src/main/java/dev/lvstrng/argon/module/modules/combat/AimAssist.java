package dev.lvstrng.argon.module.modules.combat;

import dev.lvstrng.argon.event.events.HudListener;
import dev.lvstrng.argon.event.events.MouseMoveListener;
import dev.lvstrng.argon.module.Category;
import dev.lvstrng.argon.module.Module;
import dev.lvstrng.argon.module.setting.BooleanSetting;
import dev.lvstrng.argon.module.setting.MinMaxSetting;
import dev.lvstrng.argon.module.setting.ModeSetting;
import dev.lvstrng.argon.module.setting.NumberSetting;
import dev.lvstrng.argon.utils.*;
import dev.lvstrng.argon.utils.combat.PositionPrediction;
import dev.lvstrng.argon.utils.rotation.Rotation;
import dev.lvstrng.argon.Argon;
import dev.lvstrng.argon.utils.action.ActionLifetime;
import dev.lvstrng.argon.utils.action.ActionPriorities;
import dev.lvstrng.argon.utils.action.ActionCoordinator.RotationMode;
import java.util.Comparator;
import java.util.concurrent.ThreadLocalRandom;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.EntityHitResult;
import net.minecraft.world.phys.Vec3;
import org.lwjgl.glfw.GLFW;

public final class AimAssist extends Module implements HudListener, MouseMoveListener, dev.lvstrng.argon.module.WorldStateResettable {
	private final BooleanSetting stickyAim = new BooleanSetting(EncryptedString.of("Sticky Aim"), false)
			.setDescription(EncryptedString.of("Aims at the last attacked player"));

	private final BooleanSetting onlyWeapon = new BooleanSetting(EncryptedString.of("Only Weapon"), true);

	private final BooleanSetting onLeftClick = new BooleanSetting(EncryptedString.of("On Left Click"), false)
			.setDescription(EncryptedString.of("Only gets triggered if holding down left click"));
	private final ModeSetting<AimMode> aimAt = new ModeSetting<>(EncryptedString.of("Aim At"), AimMode.Head, AimMode.class);

	private final BooleanSetting stopAtTargetVertical = new BooleanSetting(EncryptedString.of("Stop at Target Vert"), true)
			.setDescription(EncryptedString.of("Stops vertically assisting if already aiming at the entity, helps bypass anti-cheat"));

	private final BooleanSetting stopAtTargetHorizontal = new BooleanSetting(EncryptedString.of("Stop at Target Horiz"), false)
			.setDescription(EncryptedString.of("Stops horizontally assisting if already aiming at the entity, helps bypass anti-cheat"));

	private final NumberSetting radius = new NumberSetting(EncryptedString.of("Radius"), 0.1, 6, 5, 0.1);

	private final BooleanSetting seeOnly = new BooleanSetting(EncryptedString.of("See Only"), true);
	private final BooleanSetting lookAtNearest = new BooleanSetting(EncryptedString.of("Look at Nearest"), false);

	private final NumberSetting fov = new NumberSetting(EncryptedString.of("FOV"), 5, 360, 180, 1);

	private final MinMaxSetting pitchSpeed = new MinMaxSetting(EncryptedString.of("Vertical Speed"), 0, 10, 0.1, 2, 4);
	private final MinMaxSetting yawSpeed = new MinMaxSetting(EncryptedString.of("Horizontal Speed"), 0, 10, 0.1, 2, 4);

	private final NumberSetting speedChange = new NumberSetting(EncryptedString.of("Speed Delay"), 0, 1000, 250, 1)
			.setDescription(EncryptedString.of("Time in milliseconds to wait after resetting random speed"));

	private final NumberSetting randomization = new NumberSetting(EncryptedString.of("Chance"), 0, 100, 50, 1);

	private final BooleanSetting yawAssist = new BooleanSetting(EncryptedString.of("Horizontal"), true);
	private final BooleanSetting pitchAssist = new BooleanSetting(EncryptedString.of("Vertical"), true);

	private final NumberSetting waitFor = new NumberSetting(EncryptedString.of("Wait on Move"), 0, 1000, 0, 1)
			.setDescription(EncryptedString.of("After you move your mouse aim assist will stop working for the selected amount of time"));

	private final ModeSetting<LerpMode> lerp = new ModeSetting<>(EncryptedString.of("Lerp"), LerpMode.Normal, LerpMode.class)
			.setDescription(EncryptedString.of("Linear interpolation to use to rotate"));

	private final ModeSetting<PosMode> posMode = new ModeSetting<>(EncryptedString.of("Pos mode"), PosMode.Normal, PosMode.class)
			.setDescription(EncryptedString.of("Precision of the target position"));
	private final ModeSetting<TargetPriority> targetPriority = new ModeSetting<>(EncryptedString.of("Target Priority"),
			TargetPriority.Distance, TargetPriority.class);
	private final BooleanSetting targetPrediction = new BooleanSetting(EncryptedString.of("Target Prediction"), false);
	private final NumberSetting predictionTicks = new NumberSetting(EncryptedString.of("Prediction Ticks"), 0, 5, 1, 1)
			.visibleWhen(targetPrediction::getValue);
	private final NumberSetting reactionDelay = new NumberSetting(EncryptedString.of("Reaction Delay"), 0, 500, 0, 5)
			.setDescription(EncryptedString.of("Time in milliseconds before assisting toward a newly selected target"));
	private final NumberSetting aimVariance = new NumberSetting(EncryptedString.of("Aim Variance"), 0, 2, 0, 0.05)
			.setDescription(EncryptedString.of("Stable per-target aim offset in degrees"));

	private final TimerUtils timer = new TimerUtils();
	private final TimerUtils resetSpeed = new TimerUtils();
	private boolean move;
	private float pitch, yaw;
	private int lastChanceTick = Integer.MIN_VALUE;
	private boolean chancePassed;
	private Player selectedTarget;
	private long targetAcquiredAt;
	private float targetYawOffset;
	private float targetPitchOffset;

	@SuppressWarnings("unused")
	public enum PosMode {
		Normal, Lerped
	}

	public enum AimMode {
		Head, Chest, Legs
	}

	public enum LerpMode {
		Normal, Smoothstep, EaseOut
	}

	public enum TargetPriority {
		Distance, Crosshair, Health, Armor
	}

	public AimAssist() {
		super(EncryptedString.of("Aim Assist"),
				EncryptedString.of("Automatically aims at players for you"),
				-1,
				Category.COMBAT);

		addSettings(stickyAim, onlyWeapon, onLeftClick, aimAt, stopAtTargetVertical, stopAtTargetHorizontal, radius, seeOnly, lookAtNearest, fov, pitchSpeed, yawSpeed, speedChange, randomization, yawAssist, pitchAssist, waitFor, lerp, posMode,
				targetPriority, targetPrediction, predictionTicks, reactionDelay, aimVariance);
	}

	@Override
	public void onEnable() {
		move = true;
		pitch = pitchSpeed.getRandomValueFloat();
		yaw = yawSpeed.getRandomValueFloat();

		eventManager.add(HudListener.class, this);
		eventManager.add(MouseMoveListener.class, this);

		timer.reset();
		selectedTarget = null;
		targetAcquiredAt = 0L;
		super.onEnable();
	}

	@Override
	public void onDisable() {
		eventManager.remove(HudListener.class, this);
		eventManager.remove(MouseMoveListener.class, this);
		selectedTarget = null;
		super.onDisable();
	}

	@Override
	public void onRenderHud(HudEvent event) {
		Argon.INSTANCE.getActionCoordinator().release(this, dev.lvstrng.argon.utils.action.ActionType.ROTATION);
		if (timer.delay(waitFor.getValueFloat()) && !move) {
			move = true;
			timer.reset();
		}

		if (mc.player == null || mc.level == null || mc.player.isSpectator() || !mc.player.isAlive() || mc.gui.screen() != null) {
			resetWorldState();
			return;
		}

		if (onlyWeapon.getValue() && !WorldUtils.isWeapon(mc.player.getMainHandItem()))
			return;

		if (onLeftClick.getValue() && !((dev.lvstrng.argon.imixin.IKeyBinding) mc.options.keyAttack).isActuallyPressed())
			return;

		Player target = selectTarget();
		if (stickyAim.getValue() && mc.player.getLastHurtMob() instanceof Player player
				&& WorldUtils.isValidCombatAimTarget(player)
				&& player.distanceTo(mc.player) < radius.getValue()
				&& (!seeOnly.getValue() || mc.player.hasLineOfSight(player)))
			target = player;

		if (target == null)
		{
			selectedTarget = null;
			return;
		}

		if (target != selectedTarget) {
			selectedTarget = target;
			targetAcquiredAt = System.nanoTime();
			rollAimVariance();
		}
		if ((System.nanoTime() - targetAcquiredAt) / 1_000_000L < reactionDelay.getValueLong()) return;

		if(resetSpeed.delay(speedChange.getValueFloat())) {
			pitch = pitchSpeed.getRandomValueFloat();
			yaw = yawSpeed.getRandomValueFloat();
			rollAimVariance();
			resetSpeed.reset();
		}

		float tickDelta = posMode.isMode(PosMode.Normal) ? 1.0F : RenderUtils.tickProgress();
		AABB targetBox = Backtrack.getHittableBox(target, tickDelta);
		if (targetPrediction.getValue()) {
			Vec3 predicted = PositionPrediction.predict(target, predictionTicks.getValueInt(), true);
			targetBox = targetBox.move(predicted.subtract(target.position()));
		}
		double height = targetBox.getYsize();
		double targetY = switch (aimAt.getMode()) {
			case Head -> targetBox.maxY - height * 0.12D;
			case Chest -> targetBox.minY + height * 0.62D;
			case Legs -> targetBox.minY + height * 0.28D;
		};
		Vec3 targetPos = new Vec3(
				(targetBox.minX + targetBox.maxX) * 0.5D,
				targetY,
				(targetBox.minZ + targetBox.maxZ) * 0.5D);

		if (lookAtNearest.getValue()) {
			Vec3 eye = mc.player.getEyePosition();
			targetPos = new Vec3(Mth.clamp(eye.x, targetBox.minX, targetBox.maxX), targetY,
					Mth.clamp(eye.z, targetBox.minZ, targetBox.maxZ));
		}

		Rotation baseRotation = RotationUtils.getDirection(mc.player, targetPos);
		Rotation rotation = new Rotation(baseRotation.yaw() + targetYawOffset,
				Mth.clamp(baseRotation.pitch() + targetPitchOffset, -90.0D, 90.0D));

		double angleToRotation = RotationUtils.getAngleToRotation(rotation);
		if (angleToRotation > (double) fov.getValueInt() / 2)
			return;

		float yawStrength = timeAdjustedStrength(yaw / 50.0F);
		float pitchStrength = timeAdjustedStrength(pitch / 50.0F);

		float yaw = mc.player.getYRot();
		float pitch = mc.player.getXRot();

		if (lerp.isMode(LerpMode.Smoothstep)) {
			yaw = (float) smoothStepLerp(yawStrength, mc.player.getYRot(), (float) rotation.yaw());
			pitch = (float) smoothStepLerp(pitchStrength, mc.player.getXRot(), (float) rotation.pitch());
		}

		if (lerp.isMode(LerpMode.Normal)) {
			yaw = lerp(yawStrength, mc.player.getYRot(), (float) (rotation.yaw()));
			pitch = lerp(pitchStrength, mc.player.getXRot(), (float) (rotation.pitch()));
		}

		if (lerp.isMode(LerpMode.EaseOut)) {
			yaw = (float) easeOutBackDegrees(mc.player.getYRot(), rotation.yaw(), yawStrength);
			pitch = (float) easeOutBackDegrees(mc.player.getXRot(), rotation.pitch(), pitchStrength);
		}

		if (lastChanceTick != mc.player.tickCount) {
			lastChanceTick = mc.player.tickCount;
			chancePassed = MathUtils.randomInt(1, 100) <= randomization.getValueInt();
		}
		if (chancePassed) {
			if (move) {
				boolean alreadyOnTarget = WorldUtils.getHitResult(radius.getValue()) instanceof EntityHitResult hitResult
						&& hitResult.getEntity() == target;
				float requestedYaw = yawAssist.getValue()
						&& !(stopAtTargetHorizontal.getValue() && alreadyOnTarget)
						? yaw : mc.player.getYRot();
				float requestedPitch = pitchAssist.getValue()
						&& !(stopAtTargetVertical.getValue() && alreadyOnTarget)
						? pitch : mc.player.getXRot();
				Argon.INSTANCE.getActionCoordinator().requestRotation(this,
						new Rotation(requestedYaw, requestedPitch), RotationMode.VISIBLE,
						ActionPriorities.PASSIVE_ASSIST, ActionLifetime.CURRENT_TICK, 1,
						"aim assist target tracking");
			}
		}
	}

	@Override
	public void resetWorldState() {
		selectedTarget = null;
		lastChanceTick = Integer.MIN_VALUE;
		chancePassed = false;
		targetAcquiredAt = 0;
	}

	private Player selectTarget() {
		Comparator<Player> comparator = switch (targetPriority.getMode()) {
			case Distance -> Comparator.comparingDouble(player -> player.distanceToSqr(mc.player));
			case Crosshair -> Comparator.comparingDouble(this::angleTo);
			case Health -> Comparator.comparingDouble(player -> player.getHealth() + player.getAbsorptionAmount());
			case Armor -> Comparator.comparingDouble(player -> player.getAttributeValue(Attributes.ARMOR));
		};
		return mc.level.players().stream()
				.filter(WorldUtils::isValidCombatAimTarget)
				.filter(player -> player.distanceTo(mc.player) <= radius.getValue())
				.filter(player -> !seeOnly.getValue() || mc.player.hasLineOfSight(player))
				.filter(player -> fov.getValue() >= 360.0D || angleTo(player) <= fov.getValue() * 0.5D)
				.min(comparator)
				.orElse(null);
	}

	private double angleTo(Player player) {
		AABB box = Backtrack.getHittableBox(player, RenderUtils.tickProgress());
		Rotation rotation = RotationUtils.getDirection(mc.player, box.getCenter());
		double yawDifference = Mth.wrapDegrees(rotation.yaw() - mc.player.getYRot());
		double pitchDifference = Mth.wrapDegrees(rotation.pitch() - mc.player.getXRot());
		return Math.hypot(yawDifference, pitchDifference);
	}

	private void rollAimVariance() {
		float spread = aimVariance.getValueFloat();
		if (spread <= 0.0F) {
			targetYawOffset = 0.0F;
			targetPitchOffset = 0.0F;
			return;
		}
		targetYawOffset = (float) ThreadLocalRandom.current().nextDouble(-spread, spread);
		targetPitchOffset = (float) ThreadLocalRandom.current().nextDouble(-spread, spread);
	}

	private float timeAdjustedStrength(float perTickStrength) {
		float clamped = Mth.clamp(perTickStrength, 0.0F, 1.0F);
		float elapsedTicks = Math.max(0.0F, RenderUtils.frameDelta());
		return (float) (1.0D - Math.pow(1.0D - clamped, elapsedTicks));
	}

	public float lerp(float delta, float start, float end) {
		return Mth.rotLerp(delta, start, end);
	}

	public static double easeOutBackDegrees(double start, double end, float speed) {
		double c1 = 1.70158;
		double c3 = 2.70158;
		double x = 1 - Math.pow(1 - (double) speed, 3);

		return start + Mth.wrapDegrees(end - start) * (1 + c3 * Math.pow(x - 1, 3) + c1 * Math.pow(x - 1, 2));
	}

	public double smoothStepLerp(double delta, double start, double end) {
		double value;
		delta = Math.max(0, Math.min(1, delta));

		double t = delta * delta * (3 - 2 * delta);

		value = start + Mth.wrapDegrees(end - start) * t;
		return value;
	}

	@Override
	public void onMouseMove(MouseMoveEvent event) {
		Argon.INSTANCE.getActionCoordinator().release(this, dev.lvstrng.argon.utils.action.ActionType.ROTATION);
		move = false;
		timer.reset();
	}
}
