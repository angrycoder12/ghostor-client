package dev.lvstrng.argon.module.modules.combat;

import dev.lvstrng.argon.event.events.ItemUseListener;
import dev.lvstrng.argon.event.events.BlockUpdateListener;
import net.minecraft.world.attribute.EnvironmentAttributes;
import dev.lvstrng.argon.event.events.TickListener;
import dev.lvstrng.argon.imixin.IKeyBinding;
import dev.lvstrng.argon.module.Category;
import dev.lvstrng.argon.module.Module;
import dev.lvstrng.argon.module.WorldStateResettable;
import dev.lvstrng.argon.module.setting.BooleanSetting;
import dev.lvstrng.argon.module.setting.NumberSetting;
import dev.lvstrng.argon.utils.*;
import org.lwjgl.glfw.GLFW;

import java.util.HashSet;
import java.util.Set;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.component.DataComponents;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.ShieldItem;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;

//not mine
public final class AnchorMacro extends Module implements TickListener, BlockUpdateListener, WorldStateResettable {
	private final BooleanSetting whileUse = new BooleanSetting(EncryptedString.of("While Use"), true).setDescription(EncryptedString.of("If it should trigger while eating/using shield"));
	private final BooleanSetting stopOnKill = new BooleanSetting(EncryptedString.of("Stop on Kill"), false).setDescription(EncryptedString.of("Doesn't anchor if body nearby"));
	private final NumberSetting switchDelay = new NumberSetting(EncryptedString.of("Switch Delay"), 0, 20, 0, 1);
	private final NumberSetting switchChance = new NumberSetting(EncryptedString.of("Switch Chance"), 0, 100, 100, 1);
	private final NumberSetting placeChance = new NumberSetting(EncryptedString.of("Place Chance"), 0, 100, 100, 1).setDescription(EncryptedString.of("Randomization"));
	private final NumberSetting glowstoneDelay = new NumberSetting(EncryptedString.of("Glowstone Delay"), 0, 20, 0, 1);
	private final NumberSetting glowstoneChance = new NumberSetting(EncryptedString.of("Glowstone Chance"), 0, 100, 100, 1);
	private final NumberSetting explodeDelay = new NumberSetting(EncryptedString.of("Explode Delay"), 0, 20, 0, 1);
	private final NumberSetting explodeChance = new NumberSetting(EncryptedString.of("Explode Chance"), 0, 100, 100, 1);
	private final NumberSetting explodeSlot = new NumberSetting(EncryptedString.of("Explode Slot"), 1, 9, 1, 1);
	private final BooleanSetting onlyOwn = new BooleanSetting(EncryptedString.of("Only Own"), false);
	private final BooleanSetting onlyCharge = new BooleanSetting(EncryptedString.of("Only Charge"), false);

	private int switchClock = 0;
	private int glowstoneClock = 0;
	private int explodeClock = 0;
	private int borrowedSlot = -1;
	private int previousSlot = -1;
	private boolean useKeySuppressed;

	private BlockPos pendingAnchor;
	private int pendingUntil;
	private final Set<BlockPos> ownedAnchors = new HashSet<>();

	public AnchorMacro() {
		super(EncryptedString.of("Anchor Macro"),
				EncryptedString.of("Automatically blows up respawn anchors for you"),
				-1,
				Category.COMBAT);
		addSettings(whileUse, stopOnKill, placeChance, switchDelay, switchChance, glowstoneDelay, glowstoneChance, explodeDelay, explodeChance, explodeSlot, onlyOwn, onlyCharge);
	}

	@Override
	public void onEnable() {
		eventManager.add(TickListener.class, this);

		eventManager.add(BlockUpdateListener.class, this);
		switchClock = 0;
		glowstoneClock = 0;
		explodeClock = 0;
		ownedAnchors.clear();
		pendingAnchor = null;
		previousSlot = -1;
		useKeySuppressed = false;
		super.onEnable();
	}

	@Override
	public void onDisable() {
		eventManager.remove(TickListener.class, this);

		eventManager.remove(BlockUpdateListener.class, this);
		restoreSlot();
		ownedAnchors.clear();
		pendingAnchor = null;
		super.onDisable();
	}

	@Override
	public void resetWorldState() {
		restoreSlot();
		ownedAnchors.clear();
		pendingAnchor = null;
		switchClock = 0;
		glowstoneClock = 0;
		explodeClock = 0;
	}

	@Override
	public void onTick() {
		if (mc.player == null || mc.level == null || mc.gameMode == null) {
			restoreSlot();
			ownedAnchors.clear();
			pendingAnchor = null;
			return;
		}

		if (mc.gui.screen() != null || AutoGap.pausesDirectCombat() || mc.level.environmentAttributes().getDimensionValue(EnvironmentAttributes.RESPAWN_ANCHOR_WORKS)) {
			restoreSlot();
			return;
		}

		if (pendingAnchor != null && mc.player.tickCount > pendingUntil) pendingAnchor = null;
		boolean rightClickDown = ((IKeyBinding) mc.options.keyUse).isActuallyPressed();
		if (!rightClickDown) {
			restoreSlot();
			return;
		}
		if (!(mc.hitResult instanceof BlockHitResult targetHit)
				|| !BlockUtils.isBlock(targetHit.getBlockPos(), Blocks.RESPAWN_ANCHOR)) {
			restoreSlot();
			return;
		}

		if (((mc.player.getMainHandItem().getItem().components().has(DataComponents.FOOD) || mc.player.getMainHandItem().getItem() instanceof ShieldItem || mc.player.getOffhandItem().getItem() instanceof ShieldItem || mc.player.getOffhandItem().getItem().components().has(DataComponents.FOOD)) && mc.player.isUsingItem()) && !whileUse.getValue()) {
			restoreSlot();
			return;
		}

		if(stopOnKill.getValue() && WorldUtils.isDeadBodyNearby()) {
			restoreSlot();
			return;
		}

		int randomInt = MathUtils.randomInt(1, 100);

		if (rightClickDown) {
			BlockHitResult hit = targetHit;
					if (onlyOwn.getValue() && !ownedAnchors.contains(hit.getBlockPos()))
					{
						restoreSlot();
						return;
					}

					mc.options.keyUse.setDown(false);
					useKeySuppressed = true;

					if (BlockUtils.isAnchorNotCharged(hit.getBlockPos())) {
						randomInt = MathUtils.randomInt(1, 100);

						if (randomInt <= placeChance.getValueInt()) {
							if (!mc.player.getMainHandItem().is(Items.GLOWSTONE)) {
								if (switchClock != switchDelay.getValueInt()) {
									switchClock++;
									return;
								}

								randomInt = MathUtils.randomInt(1, 100);

								if(randomInt <= switchChance.getValueInt()) {
									switchClock = 0;
									captureSlot();
									if (InventoryUtils.selectItemFromHotbar(Items.GLOWSTONE)) borrowedSlot = mc.player.getInventory().getSelectedSlot();
								}
							}

							if (mc.player.getMainHandItem().is(Items.GLOWSTONE)) {
								if (glowstoneClock != glowstoneDelay.getValueInt()) {
									glowstoneClock++;
									return;
								}

								randomInt = MathUtils.randomInt(1, 100);

								if(randomInt <= glowstoneChance.getValueInt()) {
									glowstoneClock = 0;

									WorldUtils.placeBlock(hit, true);
								}
							}
						}
					}

					if (BlockUtils.isAnchorCharged(hit.getBlockPos())) {
						if (onlyCharge.getValue()) {
							restoreSlot();
							return;
						}
						int slot = explodeSlot.getValueInt() - 1;

						if (mc.player.getInventory().getSelectedSlot() != slot) {
							if (switchClock != switchDelay.getValueInt()) {
								switchClock++;
								return;
							}

							if(randomInt <= switchChance.getValueInt()) {
								switchClock = 0;
								captureSlot();
								borrowedSlot = slot;
								InventoryUtils.setInvSlot(slot);
							}
						}

						if (mc.player.getInventory().getSelectedSlot() == slot) {
							if (explodeClock != explodeDelay.getValueInt()) {
								explodeClock++;
								return;
							}

							randomInt = MathUtils.randomInt(1, 100);

							if(randomInt <= explodeChance.getValueInt()) {
								explodeClock = 0;

								if (WorldUtils.placeBlock(hit, true)) ownedAnchors.remove(hit.getBlockPos());
							}
						}
					}
		}
	}

	private void captureSlot() {
		if (previousSlot == -1 && mc.player != null)
			previousSlot = mc.player.getInventory().getSelectedSlot();
	}

	private void restoreSlot() {
		if (previousSlot != -1 && mc.player != null && mc.player.getInventory().getSelectedSlot() == borrowedSlot)
			InventoryUtils.setInvSlot(previousSlot);
		previousSlot = -1;
		if (useKeySuppressed) {
			((IKeyBinding) mc.options.keyUse).resetPressed();
			useKeySuppressed = false;
		}
	}

	public void observePlacement(BlockPos placed) {
		if (!isEnabled() || isClientDisabled() || mc.player == null) return;
		pendingAnchor = placed.immutable();
		pendingUntil = mc.player.tickCount + 20;
	}

	@Override public void onBlockUpdate(BlockUpdateEvent event) {
		if (!event.state.is(Blocks.RESPAWN_ANCHOR)) ownedAnchors.remove(event.pos);
		else if (event.pos.equals(pendingAnchor) && mc.player != null && mc.player.tickCount <= pendingUntil)
			ownedAnchors.add(event.pos);
		if (event.pos.equals(pendingAnchor)) pendingAnchor = null;
	}
}
