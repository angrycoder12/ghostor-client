package dev.lvstrng.argon.mixin;

import com.mojang.blaze3d.platform.Window;
import dev.lvstrng.argon.Argon;
import dev.lvstrng.argon.event.EventManager;
import dev.lvstrng.argon.event.events.*;
import dev.lvstrng.argon.module.modules.render.BlockESP;
import dev.lvstrng.argon.world.WorldDiscoveryDatabase;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import org.jetbrains.annotations.Nullable;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(Minecraft.class)
public class MinecraftClientMixin {
	@Inject(method = "setLevel", at = @At("HEAD"))
	private void ghostor$resetWorldState(ClientLevel newLevel, CallbackInfo ci) {
		if (Argon.INSTANCE != null && Argon.INSTANCE.getModuleManager() != null) {
			Argon.INSTANCE.getModuleManager().resetWorldState();
			if (Argon.INSTANCE.rotatorManager != null) Argon.INSTANCE.rotatorManager.resetWorldState();
		}
	}

	@Shadow
	@Nullable
	public ClientLevel level;

	@Shadow
	@Final
	private Window window;

	@Inject(method = "tick", at = @At("HEAD"))
	private void onTick(CallbackInfo ci) {
		if (level != null) {
			Argon.INSTANCE.getConfigManager().applyActiveWhenWorldReady();
			Argon.INSTANCE.getActionCoordinator().beginTick();
			TickListener.TickEvent event = new TickListener.TickEvent();

			EventManager.fire(event);
			Argon.INSTANCE.getActionCoordinator().commitTickActions();
		}
	}

	@Inject(method = "resizeGui", at = @At("HEAD"))
	private void onResolutionChanged(CallbackInfo ci) {
		EventManager.fire(new ResolutionListener.ResolutionEvent(this.window));
	}

	@Inject(method = "startUseItem", at = @At("HEAD"), cancellable = true)
	private void onItemUse(CallbackInfo ci) {
		ItemUseListener.ItemUseEvent event = new ItemUseListener.ItemUseEvent();

		EventManager.fire(event);
		if (event.isCancelled()) ci.cancel();
	}

	@Inject(method = "startAttack", at = @At("HEAD"), cancellable = true)
	private void onAttack(CallbackInfoReturnable<Boolean> cir) {
		AttackListener.AttackEvent event = new AttackListener.AttackEvent();

		EventManager.fire(event);
		if (event.isCancelled()) cir.setReturnValue(false);
	}

	@Inject(method = "continueAttack", at = @At("HEAD"), cancellable = true)
	private void onBlockBreaking(boolean breaking, CallbackInfo ci) {
		if (!breaking) return; // Vanilla must release any active mining operation.
		BlockBreakingListener.BlockBreakingEvent event = new BlockBreakingListener.BlockBreakingEvent();

		EventManager.fire(event);
		if (event.isCancelled()) ci.cancel();
	}

	@Inject(method = "close", at = @At("HEAD"))
	private void onClose(CallbackInfo ci) {
		BlockESP.onClientClosing();
		WorldDiscoveryDatabase.get().flushNow();
		Argon.INSTANCE.getConfigManager().shutdown();
	}
}
