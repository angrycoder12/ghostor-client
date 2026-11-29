package dev.lvstrng.argon.mixin;

import com.llamalad7.mixinextras.sugar.Share;
import com.llamalad7.mixinextras.sugar.ref.LocalBooleanRef;
import com.llamalad7.mixinextras.sugar.ref.LocalRef;
import dev.lvstrng.argon.module.modules.combat.AnchorMacro;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.item.Items;
import net.minecraft.world.phys.BlockHitResult;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import dev.lvstrng.argon.Argon;
import dev.lvstrng.argon.event.EventManager;
import dev.lvstrng.argon.event.events.EntityAttackListener;
import dev.lvstrng.argon.module.modules.misc.NoBreakDelay;
import net.minecraft.client.multiplayer.MultiPlayerGameMode;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import org.objectweb.asm.Opcodes;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.Redirect;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(MultiPlayerGameMode.class)
public class ClientPlayerInteractionManagerMixin {
	@Shadow
	private int destroyDelay;

	@Redirect(method = "continueDestroyBlock",
			at = @At(value = "FIELD", target = "Lnet/minecraft/client/multiplayer/MultiPlayerGameMode;destroyDelay:I", opcode = Opcodes.GETFIELD, ordinal = 0))
	public int updateBlockBreakingProgress(MultiPlayerGameMode clientPlayerInteractionManager) {
		int cooldown = this.destroyDelay;
		return Argon.INSTANCE.getModuleManager().getModule(NoBreakDelay.class).isEnabled() ? 0 : cooldown;
	}

	@Inject(method = "useItemOn", at = @At("HEAD"))
	private void ghostor$captureAnchorPlacement(LocalPlayer player, InteractionHand hand, BlockHitResult hit,
			CallbackInfoReturnable<InteractionResult> cir, @Share("anchor") LocalRef<BlockPos> anchor) {
		if (!player.getItemInHand(hand).is(Items.RESPAWN_ANCHOR)) return;
		var context = new net.minecraft.world.item.context.BlockPlaceContext(player, hand, player.getItemInHand(hand), hit);
		if (context.canPlace()) anchor.set(context.getClickedPos().immutable());
	}

	@Inject(method = "useItemOn", at = @At("RETURN"))
	private void ghostor$afterAnchorPlacement(LocalPlayer player, InteractionHand hand, BlockHitResult hit,
			CallbackInfoReturnable<InteractionResult> cir, @Share("anchor") LocalRef<BlockPos> anchor) {
		if (anchor.get() == null || !cir.getReturnValue().consumesAction()
				|| !player.level().getBlockState(anchor.get()).is(net.minecraft.world.level.block.Blocks.RESPAWN_ANCHOR)
				|| Argon.INSTANCE == null || Argon.INSTANCE.getModuleManager() == null) return;
		AnchorMacro module = Argon.INSTANCE.getModuleManager().getModule(AnchorMacro.class);
		if (module != null) module.observePlacement(anchor.get());
	}

	@Inject(method = "attack", at = @At("HEAD"))
	private void ghostor$captureAttack(Player player, Entity target, CallbackInfo ci,
			@Share("sprinting") LocalBooleanRef sprinting) {
		sprinting.set(player.isSprinting());
	}

	@Inject(method = "attack", at = @At("RETURN"))
	private void ghostor$afterEntityAttack(Player player, Entity target, CallbackInfo ci,
			@Share("sprinting") LocalBooleanRef sprinting) {
		EventManager.fire(new EntityAttackListener.EntityAttackEvent(target, sprinting.get()));
	}
}
