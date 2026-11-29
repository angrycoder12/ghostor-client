package dev.lvstrng.argon.event.events;

import com.mojang.logging.LogUtils;
import dev.lvstrng.argon.event.CancellableEvent;
import dev.lvstrng.argon.event.Listener;
import java.util.ArrayList;
import net.minecraft.network.PacketListener;
import net.minecraft.network.protocol.Packet;
import org.slf4j.Logger;


public interface PacketReceiveListener extends Listener {
	void onPacketReceive(PacketReceiveEvent event);

	class PacketReceiveEvent extends CancellableEvent<PacketReceiveListener> {
		private static final Logger LOGGER = LogUtils.getLogger();
		public Packet packet;
		/** Listener/session that received this packet; retained for ordered replay. */
		public final PacketListener listener;

		public PacketReceiveEvent(Packet packet, PacketListener listener) {
			this.packet = packet;
			this.listener = listener;
		}

		@Override
		public void fire(ArrayList<PacketReceiveListener> listeners) {
			for (PacketReceiveListener listener : listeners) {
				try {
					listener.onPacketReceive(this);
				} catch (RuntimeException exception) {
					// A client-module bug must not escape into vanilla's packet handler and
					// turn into a misleading protocol disconnect. Keep dispatching and identify
					// the failing listener in the log instead.
					LOGGER.error("Ghostor receive listener {} failed while handling {}; the packet hook remains isolated",
							listener.getClass().getName(), packet.type(), exception);
				}
			}
		}

		@Override
		public Class<PacketReceiveListener> getListenerType() {
			return PacketReceiveListener.class;
		}
	}
}
