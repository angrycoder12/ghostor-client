package dev.lvstrng.argon.mixin;

import dev.lvstrng.argon.Argon;
import dev.lvstrng.argon.module.modules.misc.FreeLook;
import net.minecraft.world.entity.Entity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(Entity.class)
public abstract class EntityTurnMixin {
	@Inject(method = "turn", at = @At("HEAD"), cancellable = true)
	private void ghostor$freeLook(double horizontal, double vertical, CallbackInfo ci) {
		if ((Object) this != Argon.mc.player) return;
		FreeLook freeLook = FreeLook.enabledInstance();
		if (freeLook == null) return;
		freeLook.turn(horizontal, vertical);
		ci.cancel();
	}
}
