package dev.lvstrng.argon.module.modules.combat;

import dev.lvstrng.argon.Argon;
import dev.lvstrng.argon.event.events.ItemUseListener;
import dev.lvstrng.argon.event.events.TickListener;
import dev.lvstrng.argon.module.Category;
import dev.lvstrng.argon.module.Module;
import dev.lvstrng.argon.module.WorldStateResettable;
import dev.lvstrng.argon.module.setting.BooleanSetting;
import dev.lvstrng.argon.module.setting.NumberSetting;
import dev.lvstrng.argon.utils.EncryptedString;
import dev.lvstrng.argon.utils.action.ActionLifetime;
import dev.lvstrng.argon.utils.action.ActionPriorities;
import dev.lvstrng.argon.utils.action.ActionType;
import dev.lvstrng.argon.utils.action.ActionCoordinator.UseMode;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.Holder;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.effect.MobEffect;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

/** Automatically consumes a suitable golden apple and restores all borrowed state. */
public final class AutoGap extends Module implements TickListener, ItemUseListener, WorldStateResettable {
    private final BooleanSetting allowEnchantedGap = new BooleanSetting(
            EncryptedString.of("Allow Enchanted Gap"), true);
    private final BooleanSetting alwaysEat = new BooleanSetting(
            EncryptedString.of("Always Eat"), false);
    private final BooleanSetting pauseCombatModules = new BooleanSetting(
            EncryptedString.of("Pause Combat Modules"), true)
            .setDescription(EncryptedString.of("Temporarily pauses modules that attack, place, or use items"));
    private final BooleanSetting beforeExpiry = new BooleanSetting(
            EncryptedString.of("Before Expiry"), false);
    private final NumberSetting expiryThreshold = new NumberSetting(
            EncryptedString.of("Expiry Threshold"), 0, 200, 60, 1)
            .visibleWhen(beforeExpiry::getValue);
    private final BooleanSetting regeneration = new BooleanSetting(
            EncryptedString.of("Regeneration"), false);
    private final BooleanSetting fireResistance = new BooleanSetting(
            EncryptedString.of("Fire Resistance"), true)
            .setDescription(EncryptedString.of("Requires an enchanted golden apple"));
    private final BooleanSetting absorption = new BooleanSetting(
            EncryptedString.of("Absorption"), false)
			.setDescription(EncryptedString.of("Refreshes absorption using a suitable golden apple"));
    private final BooleanSetting healthEnabled = new BooleanSetting(
            EncryptedString.of("Health Enabled"), true);
    private final NumberSetting healthThreshold = new NumberSetting(
            EncryptedString.of("Health Threshold"), 0, 40, 20, 0.5)
            .visibleWhen(healthEnabled::getValue);

    private boolean requiresEnchantedGap;
    private boolean eating;
    private int appleSlot = -1;
    private LocalPlayer eatingPlayer;

    public AutoGap() {
        super(EncryptedString.of("Auto Gap"),
                EncryptedString.of("Automatically eats golden apples when needed"),
                -1,
                Category.COMBAT);
        addSettings(allowEnchantedGap, alwaysEat, pauseCombatModules, beforeExpiry, expiryThreshold,
                regeneration, fireResistance, absorption, healthEnabled, healthThreshold);
    }

    @Override
    public void onEnable() {
        resetState();
        eventManager.add(TickListener.class, this, 1000);
        eventManager.add(ItemUseListener.class, this, 1000);
        super.onEnable();
    }

    @Override
    public void onDisable() {
        eventManager.remove(TickListener.class, this);
        eventManager.remove(ItemUseListener.class, this);
        stopEating();
        super.onDisable();
    }

    @Override
    public void resetWorldState() {
        stopEating();
    }

    @Override
    public void onTick() {
        if (mc.player == null || mc.level == null || mc.gameMode == null || !mc.player.isAlive()
                || mc.gui.screen() != null) {
            stopEating();
            return;
        }

        if (eating && eatingPlayer != mc.player) {
            stopEating();
            return;
        }

        if (!shouldEat()) {
            stopEating();
            return;
        }
		if (mc.player.isUsingItem() && !isEating()) {
			stopEating();
			return;
		}

        int foundSlot = isValidApple(appleSlot) ? appleSlot : findAppleSlot();
		if (foundSlot < 0) {
			stopEating();
			return;
		}
        appleSlot = foundSlot;
        eatingPlayer = mc.player;

        var coordinator = Argon.INSTANCE.getActionCoordinator();
        coordinator.requestHotbar(this, appleSlot, ActionPriorities.EMERGENCY_USE,
                ActionLifetime.TIMED, 2, "AutoGap apple slot");
        coordinator.requestUse(this, InteractionHand.MAIN_HAND, UseMode.HOLD,
                ActionPriorities.EMERGENCY_USE, ActionLifetime.TIMED, 2,
                "AutoGap emergency eating", false, true, this::useSelectedApple);
        if (pauseCombatModules.getValue()) {
            coordinator.reserveAttack(this, ActionPriorities.EMERGENCY_USE,
                    ActionLifetime.TIMED, 2, "AutoGap pauses automatic attacks while eating");
        }
    }

    @Override
    public void onItemUse(ItemUseEvent event) {
        // AutoGap uses the direct item-use path. Suppress Minecraft's crosshair-based
        // repeat while the synthetic use key is held, avoiding block/entity interaction.
        if (eating && Argon.INSTANCE.getActionCoordinator().isHoldingUse(this)) event.cancel();
    }

    public boolean isEating() {
        return isEnabled() && eating && Argon.INSTANCE.getActionCoordinator().isHoldingUse(this);
    }

    public static void onWorldChanged() {
        if (Argon.INSTANCE == null || Argon.INSTANCE.getModuleManager() == null) return;
        AutoGap autoGap = Argon.INSTANCE.getModuleManager().getModule(AutoGap.class);
        if (autoGap != null) autoGap.stopEating();
    }

    private boolean useSelectedApple() {
        if (mc.player == null || mc.gameMode == null || mc.player.getInventory().getSelectedSlot() != appleSlot || !isValidApple(appleSlot)) return false;
        if (mc.player.isUsingItem()) return false;
        InteractionResult result = mc.gameMode.useItem(mc.player, InteractionHand.MAIN_HAND);
        eating = result.consumesAction();
        return eating;
    }

    public static boolean pausesDirectCombat() {
		AutoGap gap = Argon.INSTANCE.getModuleManager().getModule(AutoGap.class);
		return gap != null && gap.pauseCombatModules.getValue() && gap.isEating();
	}

    private boolean shouldEat() {
        requiresEnchantedGap = false;
        if (alwaysEat.getValue()) return true;

        boolean needsRegeneration = regeneration.getValue() && effectNeedsRefresh(MobEffects.REGENERATION);
        boolean needsFireResistance = fireResistance.getValue() && effectNeedsRefresh(MobEffects.FIRE_RESISTANCE);
        boolean needsAbsorption = absorption.getValue() && effectNeedsRefresh(MobEffects.ABSORPTION);
		boolean needsHealth = healthEnabled.getValue()
                && mc.player.getHealth() + mc.player.getAbsorptionAmount() < healthThreshold.getValue();
        requiresEnchantedGap = needsFireResistance && !needsHealth && !needsRegeneration && !needsAbsorption;
        return needsHealth || needsRegeneration || needsFireResistance || needsAbsorption;
    }

    private boolean effectNeedsRefresh(Holder<MobEffect> effect) {
        MobEffectInstance instance = mc.player.getEffect(effect);
        return instance == null
                || beforeExpiry.getValue() && !instance.isInfiniteDuration() && instance.getDuration() <= expiryThreshold.getValueInt();
    }

    private int findAppleSlot() {
		if (!requiresEnchantedGap) {
			for (int index = 0; index < 9; index++) {
				if (mc.player.getInventory().getItem(index).is(Items.GOLDEN_APPLE)) return index;
			}
		}

		if (!allowEnchantedGap.getValue()) return -1;
        for (int index = 0; index < 9; index++) {
            ItemStack stack = mc.player.getInventory().getItem(index);
			if (stack.is(Items.ENCHANTED_GOLDEN_APPLE)) return index;
        }
        return -1;
    }

    private boolean isValidApple(int slot) {
        if (slot < 0 || slot > 8) return false;
        ItemStack stack = mc.player.getInventory().getItem(slot);
        if (stack.is(Items.ENCHANTED_GOLDEN_APPLE)) return allowEnchantedGap.getValue();
        return stack.is(Items.GOLDEN_APPLE) && !requiresEnchantedGap;
    }

    private void stopEating() {
        if (Argon.INSTANCE != null && Argon.INSTANCE.getActionCoordinator() != null) {
            Argon.INSTANCE.getActionCoordinator().release(this, ActionType.USE);
            Argon.INSTANCE.getActionCoordinator().release(this, ActionType.HOTBAR);
            Argon.INSTANCE.getActionCoordinator().release(this, ActionType.ATTACK);
        }
        resetState();
    }

    private void resetState() {
        requiresEnchantedGap = false;
        eating = false;
        appleSlot = -1;
        eatingPlayer = null;
    }
}
