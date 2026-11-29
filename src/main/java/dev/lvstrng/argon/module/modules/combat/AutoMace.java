package dev.lvstrng.argon.module.modules.combat;

import dev.lvstrng.argon.event.events.TickListener;
import dev.lvstrng.argon.module.Category;
import dev.lvstrng.argon.module.Module;
import dev.lvstrng.argon.module.WorldStateResettable;
import dev.lvstrng.argon.module.setting.BooleanSetting;
import dev.lvstrng.argon.module.setting.ModeSetting;
import dev.lvstrng.argon.module.setting.NumberSetting;
import dev.lvstrng.argon.utils.EncryptedString;
import dev.lvstrng.argon.Argon;
import dev.lvstrng.argon.utils.action.ActionCoordinator;
import dev.lvstrng.argon.utils.action.ActionLifetime;
import dev.lvstrng.argon.utils.action.ActionPriorities;
import dev.lvstrng.argon.utils.rotation.Rotation;
import dev.lvstrng.argon.utils.WorldUtils;
import dev.lvstrng.argon.utils.combat.MacePrediction;
import dev.lvstrng.argon.utils.combat.PositionPrediction;
import java.util.Comparator;
import net.minecraft.network.protocol.game.ServerboundMovePlayerPacket;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.MaceItem;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

/** Attacks a valid target with a mace only while vanilla's smash condition is active. */
public final class AutoMace extends Module implements TickListener, WorldStateResettable {
	private final NumberSetting range = new NumberSetting("Range", 2, 6, 4.5, 0.25);
	private final NumberSetting minimumFallDistance = new NumberSetting("Minimum Fall Distance", 1.5, 24, 2, 0.5);
	private final NumberSetting landingLookahead = new NumberSetting("Landing Lookahead", 1, 40, 16, 1);
	private final NumberSetting landingRadius = new NumberSetting("Landing Target Radius", 1, 8, 4, 0.25);
	private final NumberSetting minimumCooldown = new NumberSetting("Minimum Cooldown", 0.1, 1, 0.9, 0.05);
	private final BooleanSetting visibility = new BooleanSetting("Visibility", true);
	private final BooleanSetting targetPrediction = new BooleanSetting("Target Prediction", true);
	private final ModeSetting<RotationMode> rotation = new ModeSetting<>("Rotation", RotationMode.SILENT,
			RotationMode.class);
	private final BooleanSetting swing = new BooleanSetting("Swing", true);
	private final BooleanSetting switchBack = new BooleanSetting("Switch Back", true);

	private Player target;

	public AutoMace() {
		super(EncryptedString.of("Auto Mace"),
				EncryptedString.of("Uses a mace on valid targets during a real smash attack"), -1,
				Category.MACE);
		addSettings(range, minimumFallDistance, landingLookahead, landingRadius, minimumCooldown,
				visibility, targetPrediction, rotation, swing, switchBack);
	}

	@Override
	public void onEnable() {
		eventManager.add(TickListener.class, this);
		target = null;
	}

	@Override
	public void onDisable() {
		eventManager.remove(TickListener.class, this);
		target = null;
	}

	@Override
	public void onTick() {
		if (mc.player == null || mc.level == null || mc.gameMode == null || mc.gui.screen() != null
				|| mc.player.isDeadOrDying() || !MaceItem.canSmashAttack(mc.player)
				|| mc.player.fallDistance < minimumFallDistance.getValueFloat()) {
			target = null;
			return;
		}
		int maceSlot = findMace();
		if (maceSlot < 0) return;
		ItemStack mace = mc.player.getInventory().getItem(maceSlot);
		MacePrediction.Landing landing = MacePrediction.predictLanding(mc.player, landingLookahead.getValueInt());
		Vec3 landingPosition = landing == null ? mc.player.position() : landing.position();

		target = mc.level.players().stream()
				.filter(WorldUtils::isValidCombatAttackTarget)
				.filter(player -> !visibility.getValue() || mc.player.hasLineOfSight(player))
				.filter(player -> horizontalDistance(player.position(), landingPosition) <= landingRadius.getValue())
				.filter(player -> distanceToBox(player.getBoundingBox()) <= range.getValue())
				.filter(player -> mc.player.getAttackRangeWith(mace).isInRange(mc.player,
						player.getBoundingBox(), 0.0D))
				.min(Comparator.comparingDouble(this::distanceToBox))
				.orElse(null);
		if (target == null || mc.player.getAttackStrengthScale(0.0F) < minimumCooldown.getValueFloat()) return;

		Vec3 aim = targetPrediction.getValue()
				? PositionPrediction.predict(target, Math.min(3, landing == null ? 1 : landing.ticks()), true)
				: target.position();
		AABB targetBox = target.getBoundingBox().move(aim.subtract(target.position()));
		Vec3 point = targetBox.getCenter();
		var coordinator = Argon.INSTANCE.getActionCoordinator();
		coordinator.requestHotbar(this, maceSlot, ActionPriorities.IMMEDIATE_COMBAT,
				ActionLifetime.CURRENT_TICK, 1, "AutoMace mace", switchBack.getValue(), null);
		boolean rotate = !rotation.isMode(RotationMode.NONE);
		if (rotate) {
			float[] angles = rotationsTo(point);
			coordinator.requestRotation(this, new Rotation(angles[0], angles[1]),
					rotation.isMode(RotationMode.VISIBLE) ? ActionCoordinator.RotationMode.VISIBLE : ActionCoordinator.RotationMode.SILENT,
					ActionPriorities.IMMEDIATE_COMBAT, ActionLifetime.CURRENT_TICK, 1, "AutoMace aim");
		}
		Player selected = target;
		coordinator.requestAttack(this, selected, ActionPriorities.IMMEDIATE_COMBAT, "AutoMace smash",
				rotate, true, () -> mc.player.getMainHandItem().is(Items.MACE) && MaceItem.canSmashAttack(mc.player)
						&& mc.player.fallDistance >= minimumFallDistance.getValueFloat()
						&& mc.player.getAttackStrengthScale(0) >= minimumCooldown.getValueFloat()
						&& (!visibility.getValue() || mc.player.hasLineOfSight(selected)),
				() -> WorldUtils.hitEntity(selected, swing.getValue()));
	}

	private int findMace() {
		for (int slot = 0; slot < 9; slot++)
			if (mc.player.getInventory().getItem(slot).is(Items.MACE)) return slot;
		return -1;
	}

	private double distanceToBox(AABB box) {
		Vec3 eyes = mc.player.getEyePosition();
		double x = Mth.clamp(eyes.x, box.minX, box.maxX);
		double y = Mth.clamp(eyes.y, box.minY, box.maxY);
		double z = Mth.clamp(eyes.z, box.minZ, box.maxZ);
		return eyes.distanceTo(new Vec3(x, y, z));
	}

	private double distanceToBox(Player player) {
		return distanceToBox(player.getBoundingBox());
	}

	private static double horizontalDistance(Vec3 first, Vec3 second) {
		return Math.hypot(first.x - second.x, first.z - second.z);
	}

	private float[] rotationsTo(Vec3 point) {
		Vec3 delta = point.subtract(mc.player.getEyePosition());
		double horizontal = Math.hypot(delta.x, delta.z);
		return new float[] {
				mc.player.getYRot() + Mth.wrapDegrees((float) Math.toDegrees(Math.atan2(delta.z, delta.x)) - 90.0F - mc.player.getYRot()),
				mc.player.getXRot() + Mth.wrapDegrees((float) -Math.toDegrees(Math.atan2(delta.y, horizontal)) - mc.player.getXRot())
		};
	}

	@Override
	public void resetWorldState() {
		target = null;
	}

	public enum RotationMode { NONE, VISIBLE, SILENT }
}
