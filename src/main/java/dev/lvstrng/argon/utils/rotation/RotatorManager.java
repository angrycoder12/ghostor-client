package dev.lvstrng.argon.utils.rotation;

import dev.lvstrng.argon.Argon;
import dev.lvstrng.argon.event.EventManager;
import dev.lvstrng.argon.event.events.*;
import dev.lvstrng.argon.utils.RotationUtils;
import dev.lvstrng.argon.utils.action.ActionCoordinator;
import net.minecraft.network.protocol.game.ClientboundPlayerPositionPacket;
import net.minecraft.network.protocol.game.ServerboundMovePlayerPacket;
import net.minecraft.world.entity.Relative;

import static dev.lvstrng.argon.Argon.mc;


public final class RotatorManager implements PacketSendListener, BlockBreakingListener, ItemUseListener, AttackListener, MovementPacketListener, PacketReceiveListener {
	private boolean enabled;
	private boolean rotateBack;
	private boolean resetRotation;
	private final EventManager eventManager = Argon.INSTANCE.eventManager;
	private Rotation currentRotation;
	private float clientYaw, clientPitch;
	private volatile float serverYaw, serverPitch;

	public RotatorManager() {
		enabled = true;
		rotateBack = false;
		resetRotation = false;

		this.serverYaw = 0;
		this.serverPitch = 0;

		this.clientYaw = 0;
		this.clientPitch = 0;

		eventManager.add(PacketSendListener.class, this);
		eventManager.add(AttackListener.class, this);
		eventManager.add(ItemUseListener.class, this);
		// Resolve after every module has had a chance to submit its rotation request.
		eventManager.add(MovementPacketListener.class, this, -10_000);
		eventManager.add(PacketReceiveListener.class, this);
		eventManager.add(BlockBreakingListener.class, this);
	}

	public void shutDown() {
		eventManager.remove(PacketSendListener.class, this);
		eventManager.remove(AttackListener.class, this);
		eventManager.remove(ItemUseListener.class, this);
		eventManager.remove(MovementPacketListener.class, this);
		eventManager.remove(PacketReceiveListener.class, this);
		eventManager.remove(BlockBreakingListener.class, this);
	}

	public void resetWorldState() {
		if (resetRotation) resetClientRotation();
		currentRotation = null;
		enabled = true;
		rotateBack = false;
		wasDisabled = false;
		if (mc.player != null) {
			serverYaw = mc.player.getYRot();
			serverPitch = mc.player.getXRot();
		} else {
			serverYaw = 0.0F;
			serverPitch = 0.0F;
		}
	}

	public Rotation getServerRotation() {
		return new Rotation(serverYaw, serverPitch);
	}

	public void enable() {
		enabled = true;
		rotateBack = false;
	}

	public boolean isEnabled() {
		return enabled;
	}

	public void disable() {
		if (isEnabled()) {
			enabled = false;
			if (!rotateBack) rotateBack = true;
		}
	}

	public void setRotation(Rotation rotation) {
		currentRotation = rotation;
	}

	public void setRotation(double yaw, double pitch) {
		setRotation(new Rotation(yaw, pitch));
	}

	private void resetClientRotation() {
		if (mc.player == null) {
			resetRotation = false;
			return;
		}
		mc.player.setYRot(clientYaw);
		mc.player.setXRot(clientPitch);

		resetRotation = false;
	}

	public void setClientRotation(Rotation rotation) {
		if (mc.player == null) return;
		this.clientYaw = mc.player.getYRot();
		this.clientPitch = mc.player.getXRot();

		mc.player.setYRot((float) rotation.yaw());
		mc.player.setXRot((float) rotation.pitch());

		resetRotation = true;
	}

	public void setServerRotation(Rotation rotation) {
		this.serverYaw = (float) rotation.yaw();
		this.serverPitch = (float) rotation.pitch();
	}

	private boolean wasDisabled;

	@Override
	public void onAttack(AttackEvent event) {
		if (!isEnabled() && wasDisabled) {
			enabled = true;
			wasDisabled = false;
		}
	}

	@Override
	public void onItemUse(ItemUseEvent event) {
		if (!event.isCancelled() && isEnabled()) {
			enabled = false;
			wasDisabled = true;
		}
	}

	@Override
	public void onPacketSend(PacketSendEvent event) {
		if (event.packet instanceof ServerboundMovePlayerPacket packet) {
			serverYaw = packet.getYRot(serverYaw);
			serverPitch = packet.getXRot(serverPitch);
		}
	}

	@Override
	public void onBlockBreaking(BlockBreakingEvent event) {
		if (!event.isCancelled() && isEnabled()) {
			enabled = false;
			wasDisabled = true;
		}
	}

	@Override
	public void onSendMovementPackets() {
		if (mc.player == null) return;
		ActionCoordinator coordinator = Argon.INSTANCE.getActionCoordinator();
		ActionCoordinator.RotationRequest coordinated = coordinator == null
				? null : coordinator.winningRotation();
		if (coordinated != null) {
			Rotation rotation = coordinated.rotation();
			if (coordinated.mode() == ActionCoordinator.RotationMode.SILENT) {
				setClientRotation(rotation);
			} else {
				// A visible request was applied during commit. Respect subsequent mouse input.
				rotation = new Rotation(mc.player.getYRot(), mc.player.getXRot());
			}
			setServerRotation(rotation);
			return;
		}
		if (isEnabled() && currentRotation != null) {
			setClientRotation(currentRotation);
			setServerRotation(currentRotation);

			return;
		}

		if (rotateBack) {
			Rotation serverRot = new Rotation(serverYaw, serverPitch);
			Rotation clientRot = new Rotation(mc.player.getYRot(), mc.player.getXRot());

			if (RotationUtils.getTotalDiff(serverRot, clientRot) > 1) {
				Rotation smoothRotation = RotationUtils.getSmoothRotation(serverRot, clientRot, 0.2);

				setClientRotation(smoothRotation);
				setServerRotation(smoothRotation);
			} else {
				rotateBack = false;
			}
		}
	}

	/** Restores the visible view after the movement packet captured a silent rotation. */
	public void finishMovementPacket() {
		if (resetRotation) resetClientRotation();
	}

	@Override
	public void onPacketReceive(PacketReceiveEvent event) {
		if (event.packet instanceof ClientboundPlayerPositionPacket packet) {
			float changedYaw = packet.change().yRot();
			float changedPitch = packet.change().xRot();
			serverYaw = packet.relatives().contains(Relative.Y_ROT) ? serverYaw + changedYaw : changedYaw;
			serverPitch = packet.relatives().contains(Relative.X_ROT) ? serverPitch + changedPitch : changedPitch;
		}
	}
}
