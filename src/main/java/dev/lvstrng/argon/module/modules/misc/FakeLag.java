package dev.lvstrng.argon.module.modules.misc;

import dev.lvstrng.argon.event.events.PacketReceiveListener;
import dev.lvstrng.argon.event.events.PacketSendListener;
import dev.lvstrng.argon.event.events.PlayerTickListener;
import dev.lvstrng.argon.module.Category;
import dev.lvstrng.argon.module.Module;
import dev.lvstrng.argon.module.WorldStateResettable;
import dev.lvstrng.argon.module.setting.BooleanSetting;
import dev.lvstrng.argon.module.setting.MinMaxSetting;
import dev.lvstrng.argon.utils.EncryptedString;
import dev.lvstrng.argon.utils.TimerUtils;
import java.util.ArrayDeque;
import java.util.Queue;
import net.minecraft.network.Connection;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.common.ClientboundDisconnectPacket;
import net.minecraft.network.protocol.game.ClientboundExplodePacket;
import net.minecraft.network.protocol.game.ClientboundPlayerPositionPacket;
import net.minecraft.network.protocol.game.ServerboundAcceptTeleportationPacket;
import net.minecraft.network.protocol.game.ServerboundContainerClickPacket;
import net.minecraft.network.protocol.game.ServerboundInteractPacket;
import net.minecraft.network.protocol.game.ServerboundMovePlayerPacket;
import net.minecraft.network.protocol.game.ServerboundMoveVehiclePacket;
import net.minecraft.network.protocol.game.ServerboundPlayerCommandPacket;
import net.minecraft.network.protocol.game.ServerboundPlayerInputPacket;
import net.minecraft.network.protocol.game.ServerboundSwingPacket;
import net.minecraft.network.protocol.game.ServerboundUseItemPacket;
import net.minecraft.network.protocol.game.ServerboundUseItemOnPacket;
import net.minecraft.network.protocol.login.ClientboundLoginDisconnectPacket;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.item.Items;
import net.minecraft.world.phys.Vec3;

public final class FakeLag extends Module implements PlayerTickListener, PacketReceiveListener, PacketSendListener, WorldStateResettable {
	private static final int MAX_QUEUED_PACKETS = 256;
	public final Queue<Packet<?>> packetQueue = new ArrayDeque<>();
	public boolean bool;
	public Vec3 pos = Vec3.ZERO;
	public TimerUtils timerUtil = new TimerUtils();
	private final MinMaxSetting lagDelay = new MinMaxSetting(EncryptedString.of("Lag Delay"), 0, 1000, 1, 100, 200);
	private final BooleanSetting cancelOnElytra = new BooleanSetting(EncryptedString.of("Cancel on Elytra"), false)
			.setDescription(EncryptedString.of("Cancel the lagging effect when you're wearing an elytra"));

	private int delay;
	private volatile Connection activeConnection;
	private volatile boolean acceptingPackets;
	private volatile long lifecycleGeneration;
	private volatile boolean correctionPending;
	private volatile boolean correctionAccepted;
	private volatile boolean replaying;

	public FakeLag() {
		super(EncryptedString.of("Fake Lag"),
				EncryptedString.of("Makes it impossible to aim at you by creating a lagging effect"),
				-1,
				Category.MISC);
		addSettings(lagDelay, cancelOnElytra);
	}

	@Override
	public void onEnable() {
		timerUtil.reset();
		clearQueue();
		activeConnection = currentConnection();
		lifecycleGeneration++;
		acceptingPackets = true;
		correctionPending = false;
		correctionAccepted = false;
		replaying = false;
		bool = false;
		if (mc.player != null)
			pos = mc.player.position();

		delay = lagDelay.getRandomValueInt();
		eventManager.add(PlayerTickListener.class, this);
		eventManager.add(PacketSendListener.class, this);
		// Observe corrections/explosions before packet-buffering modules cancel them.
		eventManager.add(PacketReceiveListener.class, this, 1000);
		super.onEnable();
	}

	@Override
	public void onDisable() {
		synchronized (packetQueue) {
			acceptingPackets = false;
			lifecycleGeneration++;
		}
		eventManager.remove(PlayerTickListener.class, this);
		eventManager.remove(PacketSendListener.class, this);
		eventManager.remove(PacketReceiveListener.class, this);
		if (isCurrentSession(activeConnection)) flushQueuedPackets();
		discardSession();
		super.onDisable();
	}

	@Override
	public void onPacketReceive(PacketReceiveEvent event) {
		if (!acceptingPackets) return;
		if (event.packet instanceof ClientboundDisconnectPacket
				|| event.packet instanceof ClientboundLoginDisconnectPacket) {
			discardSession();
			return;
		}
		if (event.packet instanceof ClientboundPlayerPositionPacket) {
			// Movement buffered before a server correction belongs to the rejected
			// position history and must never be replayed afterward. Keep the live
			// connection identity. Network receive runs before vanilla handles this
			// packet, so key the bypass to AcceptTeleportation -> corrected MovePlayer
			// rather than consuming it on an unrelated movement packet in between.
			Connection correctedConnection = currentConnection();
			// Publish before waiting for a queue flush/send that already owns the
			// monitor. That flush checks this volatile flag between packets and aborts
			// instead of replaying the now-rejected movement history.
			correctionPending = true;
			synchronized (packetQueue) {
				// Publish the correction state and invalidate/clear the old queue as one
				// transaction. Otherwise a movement callback can capture the new
				// generation in the gap and enqueue rejected pre-correction movement.
				correctionPending = true;
				correctionAccepted = false;
				lifecycleGeneration++;
				packetQueue.clear();
				activeConnection = correctedConnection;
				replaying = false;
				bool = false;
			}
			timerUtil.reset();
			return;
		}
		Connection connection = currentConnection();
		if (mc.level == null || mc.player == null || mc.player.isDeadOrDying()
				|| connection == null || connection != activeConnection) {
			discardSession();
			return;
		}

		if (event.packet instanceof ClientboundExplodePacket) {
			flushQueuedPackets();
		}
		if (event.isCancelled()) return;
	}

	@Override
	public void onPacketSend(PacketSendEvent event) {
		long generation = lifecycleGeneration;
		if (!acceptingPackets || replaying || event.isCancelled())
			return;

		Connection connection = currentConnection();
		if (mc.level == null || mc.player == null || connection == null || !connection.isConnected()) {
			discardSession();
			return;
		}
		if (connection != activeConnection) {
			switchSession(connection);
			pos = mc.player.position();
			timerUtil.reset();
			return;
		}
		if (mc.player.isDeadOrDying()) {
			discardSession();
			return;
		}
		synchronized (packetQueue) {
			if (correctionPending) {
				if (event.packet instanceof ServerboundAcceptTeleportationPacket) {
					correctionAccepted = true;
					return;
				}
				if (isLagPacket(event.packet)) {
					if (correctionAccepted && event.packet instanceof ServerboundMovePlayerPacket) {
						correctionPending = false;
						correctionAccepted = false;
						timerUtil.reset();
						pos = mc.player.position();
					}
					return;
				}
			}
		}
		if (event.packet instanceof ServerboundUseItemPacket) {
			flushQueuedPackets();
			return;
		}
		if (mc.player.isUsingItem()) {
			flushQueuedPackets();
			return;
		}

		if (event.packet instanceof ServerboundInteractPacket || event.packet instanceof ServerboundSwingPacket
				|| event.packet instanceof ServerboundUseItemOnPacket
				|| event.packet instanceof ServerboundContainerClickPacket) {
			flushQueuedPackets();
			return;
		}

		if (cancelOnElytra.getValue() && mc.player.getItemBySlot(EquipmentSlot.CHEST).getItem() == Items.ELYTRA) {
			flushQueuedPackets();
			return;
		}

		if (!isLagPacket(event.packet))
			return;

		synchronized (packetQueue) {
			if (!acceptingPackets || generation != lifecycleGeneration
					|| connection != activeConnection || correctionPending) return;
			if (packetQueue.size() >= MAX_QUEUED_PACKETS) {
				flushQueuedPackets();
				return;
			}
			packetQueue.offer(event.packet);
		}
		event.cancel();
	}

	@Override
	public void onPlayerTick() {
		if (!acceptingPackets) return;
		Connection connection = currentConnection();
		if (mc.player == null || mc.level == null || mc.player.isDeadOrDying()
				|| connection == null || !connection.isConnected()) {
			discardSession();
			return;
		}
		if (connection != activeConnection) {
			switchSession(connection);
			pos = mc.player.position();
			timerUtil.reset();
			return;
		}
		if (timerUtil.delay(delay)) {
			if (!mc.player.isUsingItem()) {
				flushQueuedPackets();
				delay = lagDelay.getRandomValueInt();
			}
		}
	}

	@Override
	public void resetWorldState() {
		discardSession();
		pos = Vec3.ZERO;
	}

	private void flushQueuedPackets() {
		synchronized (packetQueue) {
			Connection connection = activeConnection;
			if (correctionPending || !isCurrentSession(connection)) {
				packetQueue.clear();
				if (correctionPending) {
					replaying = false;
					bool = false;
					timerUtil.reset();
					return;
				}
				discardSessionLocked();
				timerUtil.reset();
				return;
			}
			replaying = true;
			bool = true;
			try {
				Packet<?> packet;
				while ((packet = packetQueue.poll()) != null) {
					if (correctionPending) {
						packetQueue.clear();
						break;
					}
					connection.send(packet, null, false);
				}
			} finally {
				replaying = false;
				bool = false;
			}
		}
		timerUtil.reset();
		if (mc.player != null)
			pos = mc.player.position();
	}

	private void discardSession() {
		synchronized (packetQueue) {
			discardSessionLocked();
		}
		timerUtil.reset();
	}

	private void discardSessionLocked() {
		lifecycleGeneration++;
		packetQueue.clear();
		activeConnection = null;
		correctionPending = false;
		correctionAccepted = false;
		replaying = false;
		bool = false;
	}

	private void switchSession(Connection connection) {
		synchronized (packetQueue) {
			discardSessionLocked();
			activeConnection = connection;
		}
	}

	private void clearQueue() {
		synchronized (packetQueue) {
			packetQueue.clear();
		}
	}

	private Connection currentConnection() {
		return mc.getConnection() == null ? null : mc.getConnection().getConnection();
	}

	private boolean isCurrentSession(Connection connection) {
		return connection != null && connection.isConnected() && connection == currentConnection()
				&& mc.player != null && !mc.player.isDeadOrDying() && mc.level != null;
	}

	private static boolean isLagPacket(Packet<?> packet) {
		return packet instanceof ServerboundMovePlayerPacket
				|| packet instanceof ServerboundMoveVehiclePacket
				|| packet instanceof ServerboundPlayerCommandPacket
				|| packet instanceof ServerboundPlayerInputPacket;
	}
}
