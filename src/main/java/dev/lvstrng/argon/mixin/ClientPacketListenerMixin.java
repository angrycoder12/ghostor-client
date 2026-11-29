package dev.lvstrng.argon.mixin;

import dev.lvstrng.argon.Argon;
import dev.lvstrng.argon.module.modules.combat.AutoDoubleHand;
import net.minecraft.network.protocol.game.ClientboundEntityEventPacket;
import net.minecraft.world.entity.EntityEvent;
import dev.lvstrng.argon.event.EventManager;
import dev.lvstrng.argon.event.events.BlockUpdateListener;
import dev.lvstrng.argon.event.events.ChunkDataListener;
import dev.lvstrng.argon.module.modules.misc.Freecam;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.network.protocol.game.ClientboundBlockUpdatePacket;
import net.minecraft.network.protocol.game.ClientboundForgetLevelChunkPacket;
import net.minecraft.network.protocol.game.ClientboundLevelChunkWithLightPacket;
import net.minecraft.network.protocol.game.ClientboundSectionBlocksUpdatePacket;
import net.minecraft.world.level.ChunkPos;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(ClientPacketListener.class)
public final class ClientPacketListenerMixin {
	@Inject(method = "handleEntityEvent", at = @At("TAIL"))
	private void ghostor$afterDeathProtection(ClientboundEntityEventPacket packet, CallbackInfo ci) {
		if (packet.getEventId() != EntityEvent.PROTECTED_FROM_DEATH) return;
		Minecraft client = Minecraft.getInstance();
		if (client.player == null || client.level == null || packet.getEntity(client.level) != client.player
				|| Argon.INSTANCE == null || Argon.INSTANCE.getModuleManager() == null) return;
		AutoDoubleHand module = Argon.INSTANCE.getModuleManager().getModule(AutoDoubleHand.class);
		if (module != null) module.onDeathProtection();
	}

	@Inject(method = "handleForgetLevelChunk", at = @At("HEAD"), cancellable = true)
	private void ghostor$retainFreecamChunk(ClientboundForgetLevelChunkPacket packet, CallbackInfo ci) {
		Freecam freecam = Freecam.enabledInstance();
		if (freecam != null && freecam.retainChunk(packet.pos())) {
			// Cancel the complete handler so the retained chunk also keeps its light data.
			ci.cancel();
		}
	}

	@Inject(method = "handleLevelChunkWithLight", at = @At("HEAD"))
	private void ghostor$acceptReloadedFreecamChunk(ClientboundLevelChunkWithLightPacket packet,
			CallbackInfo ci) {
		Freecam freecam = Freecam.enabledInstance();
		if (freecam != null) {
			freecam.acceptChunkLoad(new ChunkPos(packet.getX(), packet.getZ()));
		}
	}

	@Inject(method = "handleLevelChunkWithLight", at = @At("TAIL"))
	private void ghostor$afterChunkData(ClientboundLevelChunkWithLightPacket packet, CallbackInfo ci) {
		Minecraft client = Minecraft.getInstance();
		if (client.level == null || !client.level.hasChunk(packet.getX(), packet.getZ())) return;
		EventManager.fire(new ChunkDataListener.ChunkDataEvent(
				client.level.getChunk(packet.getX(), packet.getZ())));
	}

	@Inject(method = "handleBlockUpdate", at = @At("TAIL"))
	private void ghostor$afterBlockUpdate(ClientboundBlockUpdatePacket packet, CallbackInfo ci) {
		EventManager.fire(new BlockUpdateListener.BlockUpdateEvent(packet.getPos(), packet.getBlockState()));
	}

	@Inject(method = "handleChunkBlocksUpdate", at = @At("TAIL"))
	private void ghostor$afterSectionBlocksUpdate(ClientboundSectionBlocksUpdatePacket packet, CallbackInfo ci) {
		packet.runUpdates((pos, state) ->
				EventManager.fire(new BlockUpdateListener.BlockUpdateEvent(pos, state)));
	}
}
