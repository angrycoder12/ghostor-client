package dev.lvstrng.argon.module.modules.misc;

import dev.lvstrng.argon.event.events.PacketReceiveListener;
import dev.lvstrng.argon.event.events.PlayerTickListener;
import dev.lvstrng.argon.module.Category;
import dev.lvstrng.argon.module.Module;
import dev.lvstrng.argon.module.WorldStateResettable;
import dev.lvstrng.argon.module.setting.MinMaxSetting;
import dev.lvstrng.argon.utils.EncryptedString;
import java.util.PriorityQueue;
import net.minecraft.network.Connection;
import net.minecraft.network.protocol.common.ClientboundDisconnectPacket;
import net.minecraft.network.protocol.common.ClientboundKeepAlivePacket;
import net.minecraft.network.protocol.common.ServerboundKeepAlivePacket;
import net.minecraft.network.protocol.login.ClientboundLoginDisconnectPacket;

public final class PingSpoof extends Module implements PacketReceiveListener, PlayerTickListener, WorldStateResettable {
	private static final int MAX_PENDING_KEEPALIVES = 64;
	private final MinMaxSetting ping = new MinMaxSetting(EncryptedString.of("Ping"), 0, 1000, 1, 0, 600)
			.setDescription(EncryptedString.of("The ping you want to achieve"));
	private final PriorityQueue<DelayedKeepAlive> pending = new PriorityQueue<>();

	private volatile Connection activeConnection;
	private volatile boolean acceptingPackets;
	private volatile long lifecycleGeneration;
	private long sequence;

	public PingSpoof() {
		super(EncryptedString.of("Ping Spoof"),
				EncryptedString.of("Holds back packets making the server think your internet connection is bad."), -1, Category.MISC);
		addSettings(ping);
	}

	@Override
	public void onEnable() {
		synchronized (pending) {
			pending.clear();
			activeConnection = currentConnection();
			lifecycleGeneration++;
			acceptingPackets = true;
		}
		eventManager.add(PacketReceiveListener.class, this);
		eventManager.add(PlayerTickListener.class, this);
		super.onEnable();
	}

	@Override
	public void onDisable() {
		synchronized (pending) {
			acceptingPackets = false;
			lifecycleGeneration++;
			releasePendingLocked(activeConnection);
			activeConnection = null;
		}
		eventManager.remove(PacketReceiveListener.class, this);
		eventManager.remove(PlayerTickListener.class, this);
		super.onDisable();
	}

	@Override
	public void onPacketReceive(PacketReceiveEvent event) {
		if (!acceptingPackets) return;
		if (event.packet instanceof ClientboundDisconnectPacket
				|| event.packet instanceof ClientboundLoginDisconnectPacket) {
			synchronized (pending) {
				lifecycleGeneration++;
				pending.clear();
				activeConnection = null;
			}
			return;
		}
		if (event.isCancelled()) return;

		if (event.packet instanceof ClientboundKeepAlivePacket packet) {
			Connection connection = currentConnection();
			if (connection == null || !connection.isConnected())
				return;
			synchronized (pending) {
				if (!acceptingPackets) return;
				if (connection != activeConnection) {
					// Session identity, generation, and queue contents change atomically so
					// a receive callback cannot enqueue into a just-cleared old session.
					lifecycleGeneration++;
					pending.clear();
					activeConnection = connection;
				}
				if (pending.size() >= MAX_PENDING_KEEPALIVES)
					return;
				int packetDelay = ping.getRandomValueInt();
				long releaseAt = System.nanoTime() + packetDelay * 1_000_000L;
				pending.offer(new DelayedKeepAlive(packet.getId(), releaseAt, sequence++, connection));
			}
			event.cancel();
		}
	}

	@Override
	public void onPlayerTick() {
		if (!acceptingPackets) return;
		Connection connection = currentConnection();
		if (mc.player == null || mc.level == null || connection == null || !connection.isConnected()) {
			synchronized (pending) {
				lifecycleGeneration++;
				pending.clear();
				activeConnection = null;
			}
			return;
		}
		synchronized (pending) {
			if (connection != activeConnection) {
				lifecycleGeneration++;
				pending.clear();
				activeConnection = connection;
				return;
			}
			long now = System.nanoTime();
			while (!pending.isEmpty() && pending.peek().releaseAtNanos <= now) {
				DelayedKeepAlive response = pending.poll();
				if (response.connection == connection && connection.isConnected()) {
					connection.send(new ServerboundKeepAlivePacket(response.id), null, false);
				}
			}
		}
	}

	@Override
	public void resetWorldState() {
		// A delayed keepalive belongs to the connection rather than a dimension.
		// Release it while the old connection is still valid; a real disconnect
		// packet has already cleared the queue in onPacketReceive.
		synchronized (pending) {
			lifecycleGeneration++;
			releasePendingLocked(activeConnection);
			activeConnection = null;
		}
	}

	private void releasePendingLocked(Connection connection) {
		while (!pending.isEmpty()) {
			DelayedKeepAlive response = pending.poll();
			if (connection != null && response.connection == connection && connection.isConnected()) {
				connection.send(new ServerboundKeepAlivePacket(response.id), null, false);
			}
		}
	}

	private Connection currentConnection() {
		return mc.getConnection() == null ? null : mc.getConnection().getConnection();
	}

	private record DelayedKeepAlive(long id, long releaseAtNanos, long sequence, Connection connection)
			implements Comparable<DelayedKeepAlive> {
		@Override
		public int compareTo(DelayedKeepAlive other) {
			int releaseOrder = Long.compare(releaseAtNanos, other.releaseAtNanos);
			return releaseOrder != 0 ? releaseOrder : Long.compare(sequence, other.sequence);
		}
	}
}
