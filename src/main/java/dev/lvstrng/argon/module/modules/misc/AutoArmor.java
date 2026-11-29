package dev.lvstrng.argon.module.modules.misc;

import dev.lvstrng.argon.event.events.TickListener;
import dev.lvstrng.argon.module.Category;
import dev.lvstrng.argon.module.Module;
import dev.lvstrng.argon.module.WorldStateResettable;
import dev.lvstrng.argon.module.setting.BooleanSetting;
import dev.lvstrng.argon.module.setting.NumberSetting;
import dev.lvstrng.argon.utils.EncryptedString;
import dev.lvstrng.argon.utils.InventoryUtils;
import net.minecraft.client.gui.screens.inventory.InventoryScreen;
import net.minecraft.core.component.DataComponents;
import net.minecraft.tags.EnchantmentTags;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.inventory.ContainerInput;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.ItemAttributeModifiers;
import net.minecraft.world.item.enchantment.EnchantmentHelper;
import net.minecraft.world.item.enchantment.ItemEnchantments;
import net.minecraft.world.item.equipment.Equippable;

/** Equips strictly better armor using the player's normal inventory menu. */
public final class AutoArmor extends Module implements TickListener, WorldStateResettable {
	private final NumberSetting delay = new NumberSetting("Delay", 0, 20, 3, 1);
	private final BooleanSetting allowInventoryScreen = new BooleanSetting("Allow Inventory Screen", true);
	private final BooleanSetting preferDurability = new BooleanSetting("Prefer Durability", true);
	private final BooleanSetting scoreEnchantments = new BooleanSetting("Score Enchantments", true);
	private int cooldown;

	public AutoArmor() {
		super(EncryptedString.of("Auto Armor"),
				EncryptedString.of("Equips better armor from your inventory"), -1, Category.MISC);
		addSettings(delay, allowInventoryScreen, preferDurability, scoreEnchantments);
	}

	@Override
	public void onEnable() {
		cooldown = 0;
		eventManager.add(TickListener.class, this);
	}

	@Override
	public void onDisable() {
		eventManager.remove(TickListener.class, this);
		cooldown = 0;
	}

	@Override
	public void onTick() {
		if (cooldown > 0) {
			cooldown--;
			return;
		}
		if (mc.player == null || mc.gameMode == null || mc.level == null || mc.player.isDeadOrDying()) return;
		if (mc.gui.screen() != null && (!allowInventoryScreen.getValue()
				|| !(mc.gui.screen() instanceof InventoryScreen))) return;
		if (mc.player.containerMenu != mc.player.inventoryMenu
				|| !mc.player.containerMenu.getCarried().isEmpty()) return;

		Candidate best = findUpgrade();
		if (best == null) return;
		int sourceMenuSlot = InventoryUtils.inventoryIndexToMenuSlot(best.inventoryIndex);
		int armorMenuSlot = armorMenuSlot(best.slot);
		if (sourceMenuSlot < 0 || armorMenuSlot < 0) return;

		int containerId = mc.player.inventoryMenu.containerId;
		mc.gameMode.handleContainerInput(containerId, sourceMenuSlot, 0, ContainerInput.PICKUP, mc.player);
		mc.gameMode.handleContainerInput(containerId, armorMenuSlot, 0, ContainerInput.PICKUP, mc.player);
		mc.gameMode.handleContainerInput(containerId, sourceMenuSlot, 0, ContainerInput.PICKUP, mc.player);
		cooldown = delay.getValueInt();
	}

	private Candidate findUpgrade() {
		Candidate best = null;
		for (int inventoryIndex = 0; inventoryIndex < 36; inventoryIndex++) {
			ItemStack stack = mc.player.getInventory().getItem(inventoryIndex);
			if (stack.isEmpty()) continue;
			Equippable equippable = stack.get(DataComponents.EQUIPPABLE);
			if (equippable == null || !isArmorSlot(equippable.slot())) continue;
			ItemStack equipped = mc.player.getItemBySlot(equippable.slot());
			if (!equipped.isEmpty() && EnchantmentHelper.hasTag(equipped, EnchantmentTags.CURSE)) continue;
			double improvement = score(stack, equippable.slot()) - score(equipped, equippable.slot());
			if (improvement <= 0.01D) continue;
			if (best == null || improvement > best.improvement)
				best = new Candidate(inventoryIndex, equippable.slot(), improvement);
		}
		return best;
	}

	private double score(ItemStack stack, EquipmentSlot slot) {
		if (stack == null || stack.isEmpty()) return 0.0D;
		ItemAttributeModifiers modifiers = stack.getOrDefault(DataComponents.ATTRIBUTE_MODIFIERS,
				ItemAttributeModifiers.EMPTY);
		double armor = modifiers.compute(Attributes.ARMOR, 0.0D, slot);
		double toughness = modifiers.compute(Attributes.ARMOR_TOUGHNESS, 0.0D, slot);
		double knockback = modifiers.compute(Attributes.KNOCKBACK_RESISTANCE, 0.0D, slot);
		double result = armor * 10.0D + toughness * 4.0D + knockback * 8.0D;
		if (scoreEnchantments.getValue()) {
			ItemEnchantments enchantments = stack.getOrDefault(DataComponents.ENCHANTMENTS, ItemEnchantments.EMPTY);
			for (var enchantment : enchantments.entrySet()) result += enchantment.getIntValue() * 0.35D;
		}
		if (preferDurability.getValue() && stack.isDamageableItem()) {
			result += (double) (stack.getMaxDamage() - stack.getDamageValue())
					/ Math.max(1, stack.getMaxDamage());
		}
		return result;
	}

	private static boolean isArmorSlot(EquipmentSlot slot) {
		return slot == EquipmentSlot.HEAD || slot == EquipmentSlot.CHEST
				|| slot == EquipmentSlot.LEGS || slot == EquipmentSlot.FEET;
	}

	private static int armorMenuSlot(EquipmentSlot slot) {
		return switch (slot) {
			case HEAD -> 5;
			case CHEST -> 6;
			case LEGS -> 7;
			case FEET -> 8;
			default -> -1;
		};
	}

	@Override
	public void resetWorldState() {
		cooldown = 0;
	}

	private record Candidate(int inventoryIndex, EquipmentSlot slot, double improvement) {}
}
