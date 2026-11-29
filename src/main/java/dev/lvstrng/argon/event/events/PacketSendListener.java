package dev.lvstrng.argon.event.events;

import com.mojang.logging.LogUtils;
import dev.lvstrng.argon.event.CancellableEvent;
import dev.lvstrng.argon.event.Listener;
import java.util.ArrayList;
import net.minecraft.network.protocol.Packet;
import org.slf4j.Logger;


public interface PacketSendListener extends Listener {
	void onPacketSend(PacketSendEvent event);

	class PacketSendEvent extends CancellableEvent<PacketSendListener> {
		private static final Logger LOGGER = LogUtils.getLogger();
		public Packet packet;

		public PacketSendEvent(Packet packet) {
			this.packet = packet;
		}

		@Override
		public void fire(ArrayList<PacketSendListener> listeners) {
			for (PacketSendListener listener : listeners) {
				try {
					listener.onPacketSend(this);
				} catch (RuntimeException exception) {
					LOGGER.error("Ghostor send listener {} failed while handling {}; the packet hook remains isolated",
							listener.getClass().getName(), packet.type(), exception);
				}
			}
		}

		@Override
		public Class<PacketSendListener> getListenerType() {
			return PacketSendListener.class;
		}
	}
}
