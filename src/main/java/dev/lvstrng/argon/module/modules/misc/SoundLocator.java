package dev.lvstrng.argon.module.modules.misc;

import dev.lvstrng.argon.event.events.GameRenderListener;
import dev.lvstrng.argon.event.events.PacketReceiveListener;
import dev.lvstrng.argon.event.events.TickListener;
import dev.lvstrng.argon.module.Category;
import dev.lvstrng.argon.module.Module;
import dev.lvstrng.argon.module.WorldStateResettable;
import dev.lvstrng.argon.module.setting.BooleanSetting;
import dev.lvstrng.argon.module.setting.ColorSetting;
import dev.lvstrng.argon.module.setting.NumberSetting;
import dev.lvstrng.argon.utils.EncryptedString;
import dev.lvstrng.argon.utils.RenderUtils;
import dev.lvstrng.argon.world.WorldDiscoveryDatabase;
import dev.lvstrng.argon.world.WorldDiscoveryDatabase.Entry;
import dev.lvstrng.argon.world.WorldDiscoveryDatabase.Kind;
import java.awt.Color;
import java.util.Map;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.game.ClientboundSoundEntityPacket;
import net.minecraft.network.protocol.game.ClientboundSoundPacket;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.AABB;

/** Marks only sound locations that the server actually sends to this client. */
public final class SoundLocator extends Module implements PacketReceiveListener, TickListener,
		GameRenderListener, WorldStateResettable {
	private final BooleanSetting chests = new BooleanSetting("Chests", true);
	private final BooleanSetting barrels = new BooleanSetting("Barrels", true);
	private final BooleanSetting shulkers = new BooleanSetting("Shulker Boxes", true);
	private final BooleanSetting enderChests = new BooleanSetting("Ender Chests", true);
	private final BooleanSetting portals = new BooleanSetting("Portals", true);
	private final BooleanSetting explosions = new BooleanSetting("Explosions", true);
	private final BooleanSetting anvils = new BooleanSetting("Anvils", false);
	private final BooleanSetting pistons = new BooleanSetting("Pistons", false);
	private final BooleanSetting doors = new BooleanSetting("Doors and Trapdoors", false);
	private final BooleanSetting noteBlocks = new BooleanSetting("Note Blocks", false);
	private final BooleanSetting playerSounds = new BooleanSetting("Player Sounds", false);
	private final BooleanSetting mobSounds = new BooleanSetting("Mob Sounds", false);
	private final NumberSetting markerLifetime = new NumberSetting("Marker Lifetime", 5, 3600, 30, 5)
			.setDescription("Seconds temporary markers remain visible");
	private final NumberSetting mergeRadius = new NumberSetting("Merge Radius", 0, 32, 4, 1);
	private final NumberSetting minimumRepeats = new NumberSetting("Minimum Repeats", 1, 20, 1, 1);
	private final BooleanSetting chatNotification = new BooleanSetting("Chat Notification", false);
	private final BooleanSetting saveDiscoveries = new BooleanSetting("Save Discoveries", false);
	private final NumberSetting maximumSavedEntries = new NumberSetting("Maximum Saved Entries", 16, 4096, 512, 16);
	private final BooleanSetting renderMarkers = new BooleanSetting("Render Markers", true);
	private final NumberSetting renderDistance = new NumberSetting("Render Distance", 16, 2048, 512, 16)
			.visibleWhen(renderMarkers::getValue);
	private final ColorSetting markerColor = new ColorSetting("Marker Color", new Color(255, 93, 180, 145))
			.visibleWhen(renderMarkers::getValue);

	public SoundLocator() {
		super(EncryptedString.of("Sound Locator"),
				EncryptedString.of("Marks interesting sound locations sent by the server"), -1, Category.BASE_HUNTING);
		addSettings(chests, barrels, shulkers, enderChests, portals, explosions, anvils,
				pistons, doors, noteBlocks, playerSounds, mobSounds, markerLifetime, mergeRadius,
				minimumRepeats, chatNotification, saveDiscoveries, maximumSavedEntries,
				renderMarkers, renderDistance, markerColor);
	}

	@Override
	public void onEnable() {
		eventManager.add(PacketReceiveListener.class, this);
		eventManager.add(TickListener.class, this);
		eventManager.add(GameRenderListener.class, this);
	}

	@Override
	public void onDisable() {
		eventManager.remove(PacketReceiveListener.class, this);
		eventManager.remove(TickListener.class, this);
		eventManager.remove(GameRenderListener.class, this);
		if (!saveDiscoveries.getValue()) WorldDiscoveryDatabase.get().clearTemporary(Kind.SOUND);
		WorldDiscoveryDatabase.get().flushNow();
	}

	@Override
	public void onPacketReceive(PacketReceiveEvent event) {
		if (event.packet instanceof ClientboundSoundPacket packet) {
			String id = packet.getSound().value().location().toString();
			double x = packet.getX();
			double y = packet.getY();
			double z = packet.getZ();
			SoundSource source = packet.getSource();
			mc.execute(() -> record(id, source, BlockPos.containing(x, y, z)));
		} else if (event.packet instanceof ClientboundSoundEntityPacket packet) {
			String id = packet.getSound().value().location().toString();
			SoundSource source = packet.getSource();
			int entityId = packet.getId();
			mc.execute(() -> {
				if (!isEnabled() || mc.level == null) return;
				Entity entity = mc.level.getEntity(entityId);
				if (entity != null) record(id, source, entity.blockPosition());
			});
		}
	}

	private void record(String soundId, SoundSource source, BlockPos pos) {
		if (!isEnabled() || mc.level == null || mc.player == null) return;
		String group = classify(soundId, source);
		if (group == null) return;
		Entry entry = WorldDiscoveryDatabase.get().upsertNearby(Kind.SOUND, pos,
				mergeRadius.getValueInt(), saveDiscoveries.getValue(), Map.of("sound:" + group, 1),
				maximumSavedEntries.getValueInt());
		if (entry != null && chatNotification.getValue()
				&& entry.count() == minimumRepeats.getValueInt()) {
			mc.player.sendSystemMessage(Component.literal("[Ghostor] " + group + " activity at "
					+ entry.pos().getX() + ", " + entry.pos().getY() + ", " + entry.pos().getZ()
					+ " (server-sent sound)"));
		}
	}

	private String classify(String id, SoundSource source) {
		String path = id.substring(id.indexOf(':') + 1);
		if (chests.getValue() && path.startsWith("block.chest.")) return "Chest";
		if (barrels.getValue() && path.startsWith("block.barrel.")) return "Barrel";
		if (shulkers.getValue() && path.startsWith("block.shulker_box.")) return "Shulker Box";
		if (enderChests.getValue() && path.startsWith("block.ender_chest.")) return "Ender Chest";
		if (portals.getValue() && (path.startsWith("block.portal.")
				|| path.startsWith("block.end_portal.") || path.startsWith("block.end_gateway."))) return "Portal";
		if (explosions.getValue() && path.contains("explode")) return "Explosion";
		if (anvils.getValue() && path.startsWith("block.anvil.")) return "Anvil";
		if (pistons.getValue() && path.startsWith("block.piston.")) return "Piston";
		if (doors.getValue() && (path.contains("door.open") || path.contains("door.close"))) return "Door";
		if (noteBlocks.getValue() && path.startsWith("block.note_block.")) return "Note Block";
		if (playerSounds.getValue() && source == SoundSource.PLAYERS) return "Player";
		if (mobSounds.getValue() && (source == SoundSource.HOSTILE || source == SoundSource.NEUTRAL)) return "Mob";
		return null;
	}

	@Override
	public void onTick() {
		long lifetime = markerLifetime.getValueLong() * 1000L;
		WorldDiscoveryDatabase database = WorldDiscoveryDatabase.get();
		database.expireTemporary(Kind.SOUND, System.currentTimeMillis() - lifetime);
		database.flushIfDue();
	}

	@Override
	public void onGameRender(GameRenderEvent event) {
		if (!renderMarkers.getValue() || mc.player == null) return;
		double maxSq = renderDistance.getValue() * renderDistance.getValue();
		for (Entry entry : WorldDiscoveryDatabase.get().currentEntries(Kind.SOUND)) {
			if (entry.count() < minimumRepeats.getValueInt()
					|| mc.player.distanceToSqr(Vec3Center.of(entry.pos())) > maxSq) continue;
			RenderUtils.renderFilledBox(new AABB(entry.pos()).inflate(0.12D), markerColor.getColor());
			RenderUtils.renderBoxOutline(new AABB(entry.pos()).inflate(0.12D),
					new Color(markerColor.getColor().getRed(), markerColor.getColor().getGreen(),
							markerColor.getColor().getBlue(), 255), 1.2F);
		}
	}

	@Override
	public void resetWorldState() {
		WorldDiscoveryDatabase.get().clearTemporary(Kind.SOUND);
	}

	private static final class Vec3Center {
		private static net.minecraft.world.phys.Vec3 of(BlockPos pos) {
			return net.minecraft.world.phys.Vec3.atCenterOf(pos);
		}
	}
}
