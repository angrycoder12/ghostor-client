package dev.lvstrng.argon.mixin;

import dev.lvstrng.argon.Argon;
import dev.lvstrng.argon.module.modules.combat.KeepSprint;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(Player.class)
public abstract class PlayerAttackMixin {
	@Unique private Vec3 ghostor$preAttackMotion;
	@Unique private boolean ghostor$preAttackSprinting;

	@Inject(method = "attack", at = @At("HEAD"))
	private void ghostor$captureSprint(Entity target, CallbackInfo ci) {
		if ((Object) this != Argon.mc.player || KeepSprint.enabledInstance() == null) return;
		Player player = (Player) (Object) this;
		ghostor$preAttackMotion = player.getDeltaMovement();
		ghostor$preAttackSprinting = player.isSprinting();
	}

	@Inject(method = "attack", at = @At("RETURN"))
	private void ghostor$restoreSprint(Entity target, CallbackInfo ci) {
		KeepSprint module = KeepSprint.enabledInstance();
		if ((Object) this != Argon.mc.player || module == null || ghostor$preAttackMotion == null) return;
		Player player = (Player) (Object) this;
		Vec3 after = player.getDeltaMovement();
		double retain = module.retainedMotion();
		player.setDeltaMovement(after.x + (ghostor$preAttackMotion.x - after.x) * retain,
				after.y, after.z + (ghostor$preAttackMotion.z - after.z) * retain);
		if (module.keepSprintState() && ghostor$preAttackSprinting) player.setSprinting(true);
		ghostor$preAttackMotion = null;
	}
}
