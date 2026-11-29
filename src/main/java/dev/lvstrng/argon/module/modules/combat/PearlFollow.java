package dev.lvstrng.argon.module.modules.combat;

import dev.lvstrng.argon.Argon;
import dev.lvstrng.argon.event.events.TickListener;
import dev.lvstrng.argon.module.Category;
import dev.lvstrng.argon.module.Module;
import dev.lvstrng.argon.module.WorldStateResettable;
import dev.lvstrng.argon.module.setting.BooleanSetting;
import dev.lvstrng.argon.module.setting.NumberSetting;
import dev.lvstrng.argon.utils.EncryptedString;
import dev.lvstrng.argon.event.events.GameRenderListener;
import dev.lvstrng.argon.utils.RenderUtils;
import java.awt.Color;
import dev.lvstrng.argon.utils.WorldUtils;
import dev.lvstrng.argon.utils.combat.PearlPathPredictor;
import dev.lvstrng.argon.utils.combat.PearlPathPredictor.Prediction;
import java.util.HashSet;
import java.util.Set;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.entity.projectile.throwableitemprojectile.ThrownEnderpearl;
import net.minecraft.world.phys.Vec3;

/** Tracks the predicted landing. The player aims and throws through vanilla use. */
public final class PearlFollow extends Module implements TickListener, GameRenderListener, WorldStateResettable {
	private final NumberSetting throwerRange = new NumberSetting("Thrower Range", 5, 200, 50, 5);
	private final NumberSetting minimumLandingDistance = new NumberSetting("Minimum Landing Distance", 0, 50, 8, 1);
	private final NumberSetting landingRange = new NumberSetting("Landing Range", 5, 200, 60, 5);
	private final BooleanSetting onlyOnGround = new BooleanSetting("Only On Ground", false);
	private final BooleanSetting targetOnly = new BooleanSetting("Kill Aura Target Only", false);

	private final Set<Integer> seenPearls = new HashSet<>();
	private final Set<Integer> current = new HashSet<>();
	private Vec3 pendingLanding;
	private int pendingAge;
	private Player owner;
	private static final Color MARKER = new Color(151, 112, 255, 225);

	public PearlFollow() {
		super(EncryptedString.of("Pearl Follow"),
				EncryptedString.of("Marks an enemy pearl's predicted landing for a manually aimed throw"), -1,
				Category.COMBAT);
		addSettings(throwerRange, minimumLandingDistance, landingRange, onlyOnGround, targetOnly);
	}

	@Override
	public void onEnable() {
		eventManager.add(TickListener.class, this);
		eventManager.add(GameRenderListener.class, this);
		resetWorldState();
	}

	@Override
	public void onDisable() {
		eventManager.remove(TickListener.class, this);
		eventManager.remove(GameRenderListener.class, this);
		resetWorldState();
	}

	@Override
	public void onTick() {
		if (mc.player == null || mc.level == null || mc.gameMode == null || mc.player.isDeadOrDying()) {
			resetWorldState();
			return;
		}
		findNewEnemyPearl();
		if (pendingLanding == null) return;
		if (++pendingAge > 60 || mc.gui.screen() != null || owner == null || owner.level() != mc.level || !WorldUtils.isValidCombatAttackTarget(owner) || !validThrower(owner)) {
			clearPending();
			return;
		}
	}

	@Override
	public void onGameRender(GameRenderEvent event) {
		if (pendingLanding == null || mc.player == null || mc.gui.screen() != null
				|| onlyOnGround.getValue() && !mc.player.onGround() || !WorldUtils.isValidCombatAttackTarget(owner)) return;
		RenderUtils.renderBoxOutline(net.minecraft.world.phys.AABB.ofSize(pendingLanding, 0.45, 0.15, 0.45),
				MARKER, 1.5F, true);
	}

	private void findNewEnemyPearl() {
		current.clear();
		for (Entity entity : mc.level.entitiesForRendering()) {
			if (!(entity instanceof ThrownEnderpearl pearl) || !pearl.isAlive()) continue;
			current.add(pearl.getId());
			if (pendingLanding != null || seenPearls.contains(pearl.getId())
					|| !(pearl.getOwner() instanceof Player owner)
					|| !WorldUtils.isValidCombatAttackTarget(owner)) continue;
			seenPearls.add(pearl.getId());
			if (!validThrower(owner)) continue;
			Prediction prediction = PearlPathPredictor.predict(pearl, 400);
			Vec3 predicted = prediction == null ? null : prediction.landingPosition();
			if (predicted == null) continue;
			double distance = mc.player.getEyePosition().distanceTo(predicted);
			if (distance < minimumLandingDistance.getValue() || distance > landingRange.getValue()) continue;
			this.owner = owner;
			pendingLanding = predicted;
			pendingAge = 0;

		}
		seenPearls.retainAll(current);
	}

	private boolean validThrower(Player owner) {
		if (targetOnly.getValue()) {
			KillAura aura = Argon.INSTANCE.getModuleManager().getModule(KillAura.class);
			LivingEntity target = aura == null ? null : aura.getTarget();
			return target instanceof Player player && player.getUUID().equals(owner.getUUID());
		}
		return mc.player.distanceTo(owner) <= throwerRange.getValue();
	}

	private void clearPending() {
		owner = null;
		pendingLanding = null;
		pendingAge = 0;

	}

	@Override
	public void resetWorldState() {
		current.clear();
		seenPearls.clear();
		clearPending();
	}
}
