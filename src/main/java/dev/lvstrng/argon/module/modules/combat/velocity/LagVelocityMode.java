package dev.lvstrng.argon.module.modules.combat.velocity;

import dev.lvstrng.argon.Argon;
import dev.lvstrng.argon.event.events.PacketReceiveListener.PacketReceiveEvent;
import dev.lvstrng.argon.module.setting.BooleanSetting;
import dev.lvstrng.argon.module.setting.NumberSetting;
import dev.lvstrng.argon.module.setting.Setting;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.BooleanSupplier;
import net.minecraft.network.Connection;
import net.minecraft.network.PacketListener;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.common.ClientboundDisconnectPacket;
import net.minecraft.network.protocol.common.ClientboundKeepAlivePacket;
import net.minecraft.network.protocol.game.ClientboundExplodePacket;
import net.minecraft.network.protocol.login.ClientboundLoginDisconnectPacket;

public final class LagVelocityMode implements VelocityModeHandler {
	private static final int MAX_PACKETS = 512;
	private final NumberSetting delay = new NumberSetting("Lag Ticks", 1, 20, 5, 1);
	private final BooleanSetting jumpReset = new BooleanSetting("Lag Jump Reset", false);
	private final List<Setting<?>> settings;
	private final ConcurrentLinkedQueue<QueuedPacket> packets = new ConcurrentLinkedQueue<>();
	private final AtomicInteger packetCount = new AtomicInteger();
	private int remainingTicks;
	private boolean lagging;
	private volatile long lifecycleGeneration;

	public LagVelocityMode(BooleanSupplier visible) {
		settings = List.of(delay.visibleWhen(visible), jumpReset.visibleWhen(visible));
	}
	@Override public List<Setting<?>> settings() { return settings; }
	@Override public synchronized void onPacket(PacketReceiveEvent event) {
		if (event.packet instanceof ClientboundDisconnectPacket
				|| event.packet instanceof ClientboundLoginDisconnectPacket) {
			reset(false);
			return;
		}
		if (!VelocityPacketUtil.isLocalVelocity(event.packet)) return;
		if (!lagging) { lagging = true; remainingTicks = delay.getValueInt(); }
		Connection connection = currentConnection();
		if (connection == null || !connection.isConnected()) return;
		packets.add(new QueuedPacket(event.packet, connection, event.listener));
		int size = packetCount.incrementAndGet();
		event.cancel();
		if (size >= MAX_PACKETS) {
			// Detach this exact bounded batch before yielding to the client thread.
			// Leaving it in the shared queue allowed Netty to keep appending beyond
			// the advertised cap while the client thread was stalled.
			List<QueuedPacket> batch = drainPackets();
			long generation = lifecycleGeneration;
			lagging = false;
			remainingTicks = 0;
			// Queue the detached batch into Minecraft's ordered packet processor before
			// returning to Netty, so later packets cannot overtake it.
			replay(batch, generation);
		}
	}
	@Override public synchronized void onTick() {
		if (!lagging || --remainingTicks > 0) return;
		flush();
		if (jumpReset.getValue() && !Argon.INSTANCE.getModuleManager().getModule(dev.lvstrng.argon.module.modules.combat.AutoJumpReset.class).isEnabled() && Argon.mc.player.onGround() && Argon.mc.player.isSprinting()) {
			Argon.mc.player.jumpFromGround();
		}
	}
	private synchronized void flush() {
		List<QueuedPacket> batch = drainPackets();
		lagging = false;
		remainingTicks = 0;
		replay(batch, lifecycleGeneration);
	}
	@Override public synchronized void reset(boolean flush) {
		lifecycleGeneration++;
		long generation = lifecycleGeneration;
		List<QueuedPacket> batch = drainPackets();
		lagging = false;
		remainingTicks = 0;
		if (flush && !batch.isEmpty()) replay(batch, generation);
	}
	private List<QueuedPacket> drainPackets() {
		List<QueuedPacket> batch = new ArrayList<>(Math.min(packetCount.get(), MAX_PACKETS));
		QueuedPacket packet;
		while ((packet = packets.poll()) != null) batch.add(packet);
		packetCount.set(0);
		return batch;
	}
	private synchronized void replay(List<QueuedPacket> batch, long generation) {
		if (generation != lifecycleGeneration) return;
		Connection connection = currentConnection();
		PacketListener listener = Argon.mc.getConnection();
		if (connection == null || !connection.isConnected()) return;
		for (QueuedPacket queued : batch) {
			if (queued.connection() != connection || queued.listener() != listener) return;
			if (!VelocityPacketUtil.schedule(queued.packet(), listener)) return;
		}
	}
	private static Connection currentConnection() {
		return Argon.mc.getConnection() == null ? null : Argon.mc.getConnection().getConnection();
	}
	private record QueuedPacket(Packet<?> packet, Connection connection, PacketListener listener) {}
}
