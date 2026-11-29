package dev.lvstrng.argon.module.modules.combat;

import dev.lvstrng.argon.Argon;
import dev.lvstrng.argon.event.events.TickListener;
import dev.lvstrng.argon.module.Category;
import dev.lvstrng.argon.module.Module;
import dev.lvstrng.argon.module.WorldStateResettable;
import dev.lvstrng.argon.module.setting.BooleanSetting;
import dev.lvstrng.argon.module.setting.MinMaxSetting;
import dev.lvstrng.argon.module.setting.NumberSetting;
import dev.lvstrng.argon.utils.EncryptedString;
import dev.lvstrng.argon.utils.TimerUtils;
import dev.lvstrng.argon.utils.WorldUtils;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.monster.zombie.Zombie;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.phys.EntityHitResult;
import net.minecraft.world.phys.HitResult;
import org.lwjgl.glfw.GLFW;
import dev.lvstrng.argon.utils.action.ActionCoordinator.UseMode;
import dev.lvstrng.argon.utils.action.ActionLifetime;
import dev.lvstrng.argon.utils.action.ActionPriorities;
import dev.lvstrng.argon.utils.action.ActionType;

/** Attacks the valid entity under the crosshair at a humanized interval. */
public final class TriggerBot extends Module implements TickListener, WorldStateResettable {
	private final BooleanSetting inScreen = new BooleanSetting(EncryptedString.of("Work In Screen"), false)
			.setDescription(EncryptedString.of("Will trigger even if youre inside a screen"));
	private final BooleanSetting whileUse = new BooleanSetting(EncryptedString.of("While Use"), false)
			.setDescription(EncryptedString.of("Will hit the player no matter if you're eating or blocking with a shield"));
	private final BooleanSetting onLeftClick = new BooleanSetting(EncryptedString.of("On Left Click"), false)
			.setDescription(EncryptedString.of("Only gets triggered if holding down left click"));
	private final BooleanSetting allItems = new BooleanSetting(EncryptedString.of("All Items"), false)
			.setDescription(EncryptedString.of("Works with all Items /THIS USES SWORD DELAY AS THE DELAY/"));
	private final MinMaxSetting swordDelay = new MinMaxSetting(EncryptedString.of("Sword Delay"), 0, 1000, 1, 540, 550)
			.setDescription(EncryptedString.of("Delay for swords"));
	private final MinMaxSetting axeDelay = new MinMaxSetting(EncryptedString.of("Axe Delay"), 0, 1000, 1, 780, 800)
			.setDescription(EncryptedString.of("Delay for axes"));
	private final BooleanSetting checkShield = new BooleanSetting(EncryptedString.of("Check Shield"), false)
			.setDescription(EncryptedString.of("Checks if the player is blocking your hits with a shield (Recommended with Shield Disabler)"));
	private final BooleanSetting onlyCritSword = new BooleanSetting(EncryptedString.of("Only Crit Sword"), false)
			.setDescription(EncryptedString.of("Only does critical hits with a sword"));
	private final BooleanSetting onlyCritAxe = new BooleanSetting(EncryptedString.of("Only Crit Axe"), false)
			.setDescription(EncryptedString.of("Only does critical hits with an axe"));
	private final BooleanSetting swing = new BooleanSetting(EncryptedString.of("Swing Hand"), true)
			.setDescription(EncryptedString.of("Whether to swing the hand or not"));
	private final BooleanSetting whileAscend = new BooleanSetting(EncryptedString.of("While Ascending"), false)
			.setDescription(EncryptedString.of("Wont hit if you're ascending from a jump, only if on ground or falling"));
	private final BooleanSetting allEntities = new BooleanSetting(EncryptedString.of("All Entities"), false)
			.setDescription(EncryptedString.of("Will attack all entities"));
	private final BooleanSetting useShield = new BooleanSetting(EncryptedString.of("Use Shield"), false)
			.setDescription(EncryptedString.of("Uses shield if it's in your offhand"));
	private final NumberSetting shieldTime = new NumberSetting(EncryptedString.of("Shield Time"), 100, 1000, 350, 1);
	private final BooleanSetting sticky = new BooleanSetting(EncryptedString.of("Same Player"), false)
			.setDescription(EncryptedString.of("Hits the player that was recently attacked, good for FFA"));
	private final TimerUtils timer = new TimerUtils();

	private int currentSwordDelay;
	private int currentAxeDelay;
	private boolean ownsShieldUse;
	private boolean shieldCycleSpent;
	private long shieldReleaseAt;

	public TriggerBot() {
		super(EncryptedString.of("Trigger Bot"), EncryptedString.of("Automatically hits players for you"), -1, Category.COMBAT);
		addSettings(inScreen, whileUse, onLeftClick, allItems, swordDelay, axeDelay, checkShield,
				whileAscend, sticky, onlyCritSword, onlyCritAxe, swing, allEntities,
				useShield, shieldTime);
	}

	@Override
	public void onEnable() {
		currentSwordDelay = swordDelay.getRandomValueInt();
		currentAxeDelay = axeDelay.getRandomValueInt();
		ownsShieldUse = false;
		shieldCycleSpent = false;
		shieldReleaseAt = 0L;
		timer.reset();
		eventManager.add(TickListener.class, this);
		super.onEnable();
	}

	@Override
	public void onDisable() {
		eventManager.remove(TickListener.class, this);
		resetShieldCycle();
		super.onDisable();
	}

	@Override
	public void onTick() {
		if (mc.player == null || mc.level == null || mc.gameMode == null || !mc.player.isAlive() || mc.player.isSpectator()) {
			resetShieldCycle();
			return;
		}

		if ((!inScreen.getValue() && mc.gui.screen() != null)
				|| (onLeftClick.getValue() && !((dev.lvstrng.argon.imixin.IKeyBinding) mc.options.keyAttack).isActuallyPressed())) {
			resetShieldCycle();
			return;
		}

		// A shield use started by this module is not a user's competing item action.
		if (mc.player.isUsingItem() && !ownsShieldUse && !whileUse.getValue()) {
			resetShieldCycle();
			return;
		}

		if (!whileAscend.getValue() && !mc.player.onGround()
				&& (mc.player.getDeltaMovement().y > 0.0D || mc.player.fallDistance <= 0.0F)) {
			resetShieldCycle();
			return;
		}

		HitResult aimHitResult = getAimHitResult();
		if (!(aimHitResult instanceof EntityHitResult hit)) {
			resetShieldCycle();
			return;
		}

		Entity entity = hit.getEntity();
		if (!isValidTarget(entity) || (sticky.getValue() && entity != mc.player.getLastHurtMob())) {
			resetShieldCycle();
			return;
		}

		if (entity instanceof Player player && checkShield.getValue() && player.isBlocking()
				&& !WorldUtils.isShieldFacingAway(player)) {
			resetShieldCycle();
			return;
		}

		ItemStack mainHandStack = mc.player.getMainHandItem();
		boolean sword = WorldUtils.isSword(mainHandStack);
		boolean axe = WorldUtils.isAxe(mainHandStack);
		if (!allItems.getValue() && !sword && !axe) {
			resetShieldCycle();
			return;
		}

		boolean requireCrit = axe && onlyCritAxe.getValue() || sword && onlyCritSword.getValue();
		if (requireCrit && !WorldUtils.isCrit(mc.player, entity)) {
			stopOwnedShield();
			return;
		}

		int attackDelay = axe && !allItems.getValue() ? currentAxeDelay : currentSwordDelay;
		if (!timer.delay(attackDelay) || mc.player.getAttackStrengthScale(0.0F) < 0.9F) {
			updateShieldUse();
			return;
		}

		Entity requestedTarget = entity;
		boolean axeAttack = axe && !allItems.getValue();
		Argon.INSTANCE.getActionCoordinator().requestAttack(this, requestedTarget,
				ActionPriorities.AUTOMATIC_COMBAT, "TriggerBot crosshair attack", false, false,
				() -> mc.player.getMainHandItem() == mainHandStack && mc.player.getAttackStrengthScale(0) >= 0.9F
						&& (!requireCrit || WorldUtils.isCrit(mc.player, requestedTarget))
						&& isValidTarget(requestedTarget) && getAimHitResult() instanceof EntityHitResult current
						&& current.getEntity() == requestedTarget,
				() -> {
					stopOwnedShield();
					if (!WorldUtils.hitEntity(requestedTarget, swing.getValue())) return;
					if (axeAttack) currentAxeDelay = axeDelay.getRandomValueInt();
					else currentSwordDelay = swordDelay.getRandomValueInt();
					timer.reset();
					shieldCycleSpent = false;
				});
	}

	private void updateShieldUse() {
		if (!useShield.getValue() || mc.player.getOffhandItem().getItem() != Items.SHIELD) {
			resetShieldCycle();
			return;
		}

		long now = timer.getCurrentMS();
		if (ownsShieldUse) {
			if (!mc.player.isUsingItem() || mc.player.getUsedItemHand() != InteractionHand.OFF_HAND) {
				ownsShieldUse = false;
			} else if (now >= shieldReleaseAt) {
				stopOwnedShield();
			} else {
				requestShieldUse(now);
			}
			return;
		}

		if (shieldCycleSpent || mc.player.isUsingItem())
			return;

		requestShieldUse(now);
	}

	private void requestShieldUse(long now) {
		Argon.INSTANCE.getActionCoordinator().requestUse(this, InteractionHand.OFF_HAND,
				UseMode.HOLD, ActionPriorities.AUTOMATIC_COMBAT, ActionLifetime.TIMED, 2,
				"TriggerBot timed shield", false, false, () -> {
					if (mc.player.isUsingItem() && mc.player.getUsedItemHand() == InteractionHand.OFF_HAND)
						return true;
					InteractionResult result = mc.gameMode.useItem(mc.player, InteractionHand.OFF_HAND);
					shieldCycleSpent = true;
					if (result.consumesAction()) {
						ownsShieldUse = true;
						shieldReleaseAt = now + shieldTime.getValueInt();
					}
					return result.consumesAction();
				});
	}

	private void stopOwnedShield() {
		if (Argon.INSTANCE != null && Argon.INSTANCE.getActionCoordinator() != null)
			Argon.INSTANCE.getActionCoordinator().release(this, ActionType.USE);
		ownsShieldUse = false;
		shieldReleaseAt = 0L;
	}

	private void resetShieldCycle() {
		stopOwnedShield();
		shieldCycleSpent = false;
	}

	@Override
	public void resetWorldState() {
		resetShieldCycle();
		timer.reset();
	}

	private boolean isValidTarget(Entity entity) {
		if (entity instanceof Player player)
			return WorldUtils.isValidCombatAttackTarget(player);

		return allEntities.getValue() && entity != null && entity.isAlive() && !entity.isRemoved();
	}

	private HitResult getAimHitResult() {
		return WorldUtils.getHitResult(mc.player.entityInteractionRange());
	}
}
