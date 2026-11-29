package dev.lvstrng.argon.module.modules.combat.velocity;

import com.mojang.logging.LogUtils;
import dev.lvstrng.argon.Argon;
import net.minecraft.network.PacketListener;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.game.ClientboundExplodePacket;
import net.minecraft.network.protocol.game.ClientboundSetEntityMotionPacket;
import net.minecraft.world.phys.Vec3;
import org.slf4j.Logger;

final class VelocityPacketUtil {
	private static final Logger LOGGER = LogUtils.getLogger();
	private VelocityPacketUtil() {}
	static boolean isLocalVelocity(Packet<?> packet) {
		return packet instanceof ClientboundSetEntityMotionPacket motion
				&& Argon.mc.player != null && motion.id() == Argon.mc.player.getId();
	}
	static Vec3 movement(Packet<?> packet) {
		if (packet instanceof ClientboundSetEntityMotionPacket motion) return motion.movement();
		if (packet instanceof ClientboundExplodePacket explosion) return explosion.playerKnockback().orElse(null);
		return null;
	}
	static Packet<?> withMovement(Packet<?> packet, Vec3 movement) {
		if (packet instanceof ClientboundSetEntityMotionPacket motion) {
			return new ClientboundSetEntityMotionPacket(motion.id(), movement);
		}
		if (packet instanceof ClientboundExplodePacket explosion) {
			return new ClientboundExplodePacket(explosion.center(), explosion.radius(), explosion.blockCount(),
					java.util.Optional.of(movement), explosion.explosionParticle(), explosion.explosionSound(),
					explosion.blockParticles());
		}
		return packet;
	}
	@SuppressWarnings({"rawtypes", "unchecked"})
	static boolean schedule(Packet<?> packet, PacketListener listener) {
		if (listener == null || listener != Argon.mc.getConnection()) return false;
		try {
			// Queue through Minecraft's ordered packet processor. Unlike mc.execute,
			// this preserves wire order relative to corrections and packets received
			// immediately after the modified/delayed packet.
			Argon.mc.packetProcessor().scheduleIfPossible(listener, (Packet) packet);
			return true;
		} catch (RuntimeException exception) {
			LOGGER.debug("Velocity rejected queued packet {}", packet.type(), exception);
			return false;
		}
	}
}
