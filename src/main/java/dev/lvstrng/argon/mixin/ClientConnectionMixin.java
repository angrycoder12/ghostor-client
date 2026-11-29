package dev.lvstrng.argon.mixin;

import dev.lvstrng.argon.event.EventManager;
import dev.lvstrng.argon.event.events.PacketReceiveListener;
import dev.lvstrng.argon.event.events.PacketSendListener;
import net.minecraft.network.Connection;
import net.minecraft.network.PacketListener;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.game.ClientGamePacketListener;
import net.minecraft.network.protocol.game.ClientboundStartConfigurationPacket;
import net.minecraft.network.protocol.game.ServerboundConfigurationAcknowledgedPacket;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;


@Mixin(Connection.class)
public class ClientConnectionMixin {

	@Inject(method = "genericsFtw", at = @At("HEAD"), cancellable = true)
	private static <T extends PacketListener> void onPacketReceive(Packet<T> packet, PacketListener listener, CallbackInfo ci) {
		// Ghostor's packet event bus is a gameplay-only surface. Login and
		// configuration packets must always reach vanilla/Fabric untouched: cancelling
		// or throwing while registries are being synchronized is reported to the user
		// only as the very broad "Network Protocol Error" disconnect reason.
		if (!(listener instanceof ClientGamePacketListener)
				|| packet instanceof ClientboundStartConfigurationPacket) return;

		PacketReceiveListener.PacketReceiveEvent event = new PacketReceiveListener.PacketReceiveEvent(packet, listener);

		EventManager.fire(event);
		if (event.isCancelled()) ci.cancel();
	}

	@Inject(method = "send(Lnet/minecraft/network/protocol/Packet;)V", at = @At("HEAD"), cancellable = true)
	private void onPacketSend(Packet<?> packet, CallbackInfo ci) {
		Connection connection = (Connection) (Object) this;
		PacketListener listener = connection.getPacketListener();
		if (!(listener instanceof ClientGamePacketListener)
				|| packet instanceof ServerboundConfigurationAcknowledgedPacket) return;

		PacketSendListener.PacketSendEvent event = new PacketSendListener.PacketSendEvent(packet);

		EventManager.fire(event);
		if (event.isCancelled()) ci.cancel();
	}
}
