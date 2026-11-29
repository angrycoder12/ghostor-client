package dev.lvstrng.argon.module.modules.misc;

import com.mojang.authlib.GameProfile;
import dev.lvstrng.argon.Argon;
import dev.lvstrng.argon.event.events.EntityAttackListener;
import dev.lvstrng.argon.event.events.PacketReceiveListener;
import dev.lvstrng.argon.event.events.TickListener;
import dev.lvstrng.argon.module.Category;
import dev.lvstrng.argon.module.Module;
import dev.lvstrng.argon.module.WorldStateResettable;
import dev.lvstrng.argon.module.setting.BooleanSetting;
import dev.lvstrng.argon.module.setting.MinMaxSetting;
import dev.lvstrng.argon.module.setting.ModeSetting;
import dev.lvstrng.argon.module.setting.NumberSetting;
import dev.lvstrng.argon.mixin.ClientboundMoveEntityPacketAccessor;
import dev.lvstrng.argon.utils.EncryptedString;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import net.minecraft.client.multiplayer.PlayerInfo;
import net.minecraft.core.component.DataComponents;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.game.ClientboundAnimatePacket;
import net.minecraft.network.protocol.game.ClientboundMoveEntityPacket;
import net.minecraft.network.protocol.game.ClientboundPlayerInfoRemovePacket;
import net.minecraft.network.protocol.game.ClientboundPlayerInfoUpdatePacket;
import net.minecraft.network.protocol.game.ClientboundRemoveEntitiesPacket;
import net.minecraft.network.protocol.game.ClientboundUpdateAttributesPacket;
import net.minecraft.tags.ItemTags;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

/**
 * A Ghostor-native recreation of LiquidBounce's current AntiBot modes. Runtime
 * evidence is deliberately world-local and is never written to configuration.
 */
public final class AntiBot extends Module implements TickListener, PacketReceiveListener,
		EntityAttackListener, WorldStateResettable {
	private static final int MAX_REASONABLE_ENTITY_ID = 1_000_000_000;
	private static final long INTAVE_LATENCY_WINDOW_MILLIS = 15L;
	private static AntiBot instance;

	private final ModeSetting<Mode> mode = new ModeSetting<>("Mode", Mode.Custom, Mode.class);
	private final BooleanSetting literalNpc = new BooleanSetting("Literal NPC", false)
			.setDescription("Marks players whose UUID is absent from the connection's player list");
	private final BooleanSetting notInTabList = new BooleanSetting("Not In Tab List", false)
			.setDescription("Marks players that are not currently listed in the tab list");
	private final BooleanSetting combinedCustom = new BooleanSetting("Combined Custom", true)
			.setDescription("Lets the Custom detector family vote in Combined mode")
			.visibleWhen(this::isCombined);
	private final BooleanSetting combinedMatrix = new BooleanSetting("Combined Matrix", true)
			.setDescription("Lets the Matrix detector family vote in Combined mode")
			.visibleWhen(this::isCombined);
	private final BooleanSetting combinedIntaveHeavy = new BooleanSetting("Combined Intave Heavy", true)
			.setDescription("Lets the Intave Heavy detector family vote in Combined mode")
			.visibleWhen(this::isCombined);
	private final BooleanSetting combinedHorizon = new BooleanSetting("Combined Horizon", true)
			.setDescription("Lets the Horizon detector family vote in Combined mode")
			.visibleWhen(this::isCombined);
	private final NumberSetting requiredDetections = new NumberSetting(
			"Required Detections", 1.0D, 4.0D, 1.0D, 1.0D)
			.setDescription("Detector families that must agree; 1 gives maximum detection")
			.visibleWhen(this::isCombined);

	private final BooleanSetting invalidGround = customBoolean("Invalid Ground", true);
	private final NumberSetting invalidGroundThreshold = new NumberSetting(
			"Invalid Ground VL", 1.0D, 50.0D, 10.0D, 1.0D)
			.visibleWhen(() -> customSettingsVisible() && invalidGround.getValue());
	private final BooleanSetting alwaysInRadius = customBoolean("Always In Radius", false);
	private final NumberSetting radius = new NumberSetting("Radius", 5.0D, 30.0D, 20.0D, 1.0D)
			.visibleWhen(() -> customSettingsVisible() && alwaysInRadius.getValue());
	private final BooleanSetting age = customBoolean("Age", false);
	private final NumberSetting minimumAge = new NumberSetting("Minimum Age", 0.0D, 120.0D, 20.0D, 1.0D)
			.visibleWhen(() -> customSettingsVisible() && age.getValue());
	private final BooleanSetting armor = customBoolean("Armor", false);
	private final BooleanSetting nameValidation = customBoolean("Name", true);
	private final MinMaxSetting nameLength = new MinMaxSetting("Name Length", 1.0D, 32.0D, 1.0D, 3.0D, 16.0D)
			.visibleWhen(() -> customSettingsVisible() && nameValidation.getValue());
	private final BooleanSetting vanillaNames = new BooleanSetting("Name Vanilla", true)
			.visibleWhen(() -> customSettingsVisible() && nameValidation.getValue());
	private final BooleanSetting cyrillicNames = new BooleanSetting("Name Cyrillic", false)
			.visibleWhen(() -> customSettingsVisible() && nameValidation.getValue());
	private final BooleanSetting cjkNames = new BooleanSetting("Name CJK", false)
			.visibleWhen(() -> customSettingsVisible() && nameValidation.getValue());

	private final BooleanSetting duplicate = customBoolean("Condition Duplicate", false);
	private final BooleanSetting noGameMode = customBoolean("Condition No Game Mode", true);
	private final BooleanSetting illegalPitch = customBoolean("Condition Illegal Pitch", true);
	private final BooleanSetting fakeEntityId = customBoolean("Condition Fake Entity ID", true);
	private final BooleanSetting needHit = customBoolean("Condition Need Hit", false);
	private final BooleanSetting illegalHealth = customBoolean("Condition Illegal Health", false);
	private final BooleanSetting swung = customBoolean("Condition Swung", false);
	private final BooleanSetting critted = customBoolean("Condition Critted", false);
	private final BooleanSetting attributes = customBoolean("Condition Attributes", false);
	private final BooleanSetting illegalScale = customBoolean("Condition Illegal Scale", false);

	private final ArmorSlotRules helmetRules = new ArmorSlotRules("Helmet", EquipmentSlot.HEAD, true, false);
	private final ArmorSlotRules chestRules = new ArmorSlotRules("Chestplate", EquipmentSlot.CHEST, false, true);
	private final ArmorSlotRules leggingsRules = new ArmorSlotRules("Leggings", EquipmentSlot.LEGS, false, false);
	private final ArmorSlotRules bootsRules = new ArmorSlotRules("Boots", EquipmentSlot.FEET, false, false);

	private final Map<Integer, Integer> invalidGroundViolations = new HashMap<>();
	private final Set<Integer> observedOutsideRadius = new HashSet<>();
	private final Set<Integer> invalidArmor = new HashSet<>();
	private final Set<Integer> hitEntities = new HashSet<>();
	private final Set<Integer> swungEntities = new HashSet<>();
	private final Set<Integer> crittedEntities = new HashSet<>();
	private final Set<Integer> attributedEntities = new HashSet<>();
	private final Set<UUID> missingGameModeProfiles = new HashSet<>();

	private final Set<UUID> matrixBots = new HashSet<>();
	private final Set<UUID> matrixSuspects = new HashSet<>();
	private final Map<UUID, MatrixArmorCheck> matrixArmorChecks = new HashMap<>();
	private final Map<UUID, IntaveSuspect> intaveSuspects = new HashMap<>();
	private final Set<UUID> intaveBots = new HashSet<>();
	private final Set<UUID> horizonBots = new HashSet<>();
	private final Map<UUID, GameProfile> knownProfiles = new HashMap<>();
	private final AtomicInteger stateEpoch = new AtomicInteger();

	private Mode activeMode = Mode.Custom;
	private int localTick;
	private boolean profilesSeeded;

	public AntiBot() {
		super(EncryptedString.of("AntiBot"),
				EncryptedString.of("Identifies suspicious players using configurable detection modes"),
				-1, Category.MISC);
		addSettings(mode, literalNpc, notInTabList,
				invalidGround, invalidGroundThreshold, alwaysInRadius, radius, age, minimumAge,
				armor, nameValidation, nameLength, vanillaNames, cyrillicNames, cjkNames,
				duplicate, noGameMode, illegalPitch, fakeEntityId, needHit, illegalHealth,
				swung, critted, attributes, illegalScale);
		helmetRules.addSettings();
		chestRules.addSettings();
		leggingsRules.addSettings();
		bootsRules.addSettings();
		addSettings(combinedCustom, combinedMatrix, combinedIntaveHeavy, combinedHorizon,
				requiredDetections);
		instance = this;
	}

	@Override
	public void onEnable() {
		stateEpoch.incrementAndGet();
		resetAllState();
		seedKnownProfiles();
		activeMode = mode.getMode();
		eventManager.add(TickListener.class, this);
		eventManager.add(PacketReceiveListener.class, this, 1400);
		eventManager.add(EntityAttackListener.class, this, 1400);
		super.onEnable();
	}

	@Override
	public void onDisable() {
		eventManager.remove(TickListener.class, this);
		eventManager.remove(PacketReceiveListener.class, this);
		eventManager.remove(EntityAttackListener.class, this);
		stateEpoch.incrementAndGet();
		resetAllState();
		super.onDisable();
	}

	@Override
	public void onTick() {
		if (mc.player == null || mc.level == null || mc.getConnection() == null) {
			resetAllState();
			return;
		}
		if (!profilesSeeded) seedKnownProfiles();

		localTick++;
		if (activeMode != mode.getMode()) {
			resetModeState();
			activeMode = mode.getMode();
		}

		if (activeMode == Mode.Custom || activeMode == Mode.Combined) tickCustom();
		if (activeMode == Mode.Matrix || activeMode == Mode.Combined) tickMatrix();
		pruneEntityState();
	}

	@Override
	public void onPacketReceive(PacketReceiveEvent event) {
		if (event.packet == null) return;
		long receivedAt = monotonicMillis();
		Packet<?> packet = event.packet;
		int epoch = stateEpoch.get();
		mc.execute(() -> {
			if (stateEpoch.get() == epoch) handlePacket(packet, receivedAt);
		});
	}

	@Override
	public void onEntityAttack(EntityAttackEvent event) {
		if ((activeMode == Mode.Custom || activeMode == Mode.Combined) && event.target != null) {
			hitEntities.add(event.target.getId());
		}
	}

	/** Authoritative bot predicate used by Ghostor combat targeting. */
	public static boolean bot(Entity entity) {
		return entity instanceof Player player && isBot(player);
	}

	/** Authoritative bot predicate used by combat and render consumers. */
	public static boolean isBot(Player player) {
		AntiBot module = enabledInstance();
		if (module == null || player == null || player == Argon.mc.player) return false;
		return module.globalBot(player) || module.modeBot(player);
	}

	/** Compatibility alias retained for PlayerESP and Nametags. */
	public static boolean renderBot(Entity entity) {
		return bot(entity);
	}

	public static void onWorldChanged() {
		AntiBot module = instance;
		if (module != null) {
			module.stateEpoch.incrementAndGet();
			module.resetAllState();
		}
	}

	@Override
	public void resetWorldState() {
		stateEpoch.incrementAndGet();
		resetAllState();
	}

	private void tickCustom() {
		double radiusSquared = radius.getValue() * radius.getValue();
		for (Player player : mc.level.players()) {
			if (player == mc.player) continue;
			if (mc.player.distanceToSqr(player) > radiusSquared) observedOutsideRadius.add(player.getId());
			if (armor.getValue()) {
				if (validArmor(player)) invalidArmor.remove(player.getId());
				else invalidArmor.add(player.getId());
			}
		}
		if (!armor.getValue()) invalidArmor.clear();
	}

	private void tickMatrix() {
		for (Player player : mc.level.players()) {
			UUID id = player.getUUID();
			if (!matrixSuspects.contains(id) || matrixBots.contains(id)) continue;
			if (matrixArmorChecks.containsKey(id)) continue;
			if (!profilePropertiesEmpty(player)) {
				matrixSuspects.remove(id);
				continue;
			}
			if (fullyArmoredAndEnchanted(player)) {
				matrixBots.add(id);
				matrixSuspects.remove(id);
				continue;
			}
			matrixArmorChecks.put(id, new MatrixArmorCheck(snapshotArmor(player), localTick + 1));
		}

		var iterator = matrixArmorChecks.entrySet().iterator();
		while (iterator.hasNext()) {
			var entry = iterator.next();
			if (entry.getValue().dueTick() > localTick) continue;
			Player player = playerByUuid(entry.getKey());
			if (player != null && profilePropertiesEmpty(player)
					&& (fullyArmoredAndEnchanted(player) || armorChanged(entry.getValue().armor(), player))) {
				matrixBots.add(entry.getKey());
			}
			matrixSuspects.remove(entry.getKey());
			iterator.remove();
		}
	}

	private void handlePacket(Packet<?> packet, long receivedAt) {
		if (!isEnabled() || isClientDisabled() || mc.level == null) return;

		if (packet instanceof ClientboundRemoveEntitiesPacket removed) {
			for (int entityId : removed.getEntityIds()) removeEntityState(entityId);
		}
		if (packet instanceof ClientboundPlayerInfoRemovePacket removed) {
			for (UUID id : removed.profileIds()) {
				removeProfileState(id);
				knownProfiles.remove(id);
			}
		}
		if (packet instanceof ClientboundPlayerInfoUpdatePacket update) {
			boolean suppliesGameMode = update.actions().contains(
					ClientboundPlayerInfoUpdatePacket.Action.UPDATE_GAME_MODE);
			if (suppliesGameMode) {
				for (ClientboundPlayerInfoUpdatePacket.Entry entry : update.entries())
					missingGameModeProfiles.remove(entry.profileId());
			} else if (update.actions().contains(ClientboundPlayerInfoUpdatePacket.Action.ADD_PLAYER)) {
				for (ClientboundPlayerInfoUpdatePacket.Entry entry : update.entries())
					missingGameModeProfiles.add(entry.profileId());
			}
		}

		if (activeMode == Mode.Combined) {
			handleCustomPacket(packet);
			handleMatrixPacket(packet);
			handleIntavePacket(packet, receivedAt);
			handleHorizonPacket(packet);
		} else if (activeMode == Mode.Custom) handleCustomPacket(packet);
		else if (activeMode == Mode.Matrix) handleMatrixPacket(packet);
		else if (activeMode == Mode.IntaveHeavy) handleIntavePacket(packet, receivedAt);
		else if (activeMode == Mode.Horizon) handleHorizonPacket(packet);

		// Keep a packet-ordered view of the tab profiles instead of consulting the
		// live connection from this deferred callback. Depending on which thread
		// delivered the packet, vanilla may already have applied it by now.
		if (packet instanceof ClientboundPlayerInfoUpdatePacket update
				&& update.actions().contains(ClientboundPlayerInfoUpdatePacket.Action.ADD_PLAYER)) {
			for (ClientboundPlayerInfoUpdatePacket.Entry entry : update.entries()) {
				if (entry.profile() != null) knownProfiles.put(entry.profileId(), entry.profile());
			}
		}
	}

	private void handleCustomPacket(Packet<?> packet) {
		if (invalidGround.getValue() && packet instanceof ClientboundMoveEntityPacket move && move.hasPosition()) {
			int id = ((ClientboundMoveEntityPacketAccessor) move).ghostor$getEntityId();
			Entity entity = mc.level.getEntity(id);
			if (entity instanceof Player && entity != mc.player) {
				int violation = invalidGroundViolations.getOrDefault(id, 0);
				// Use the packet's evidence. This callback is deferred to the client
				// thread, where the entity may already reflect the movement update.
				if (move.isOnGround() && move.getYa() != 0) {
					invalidGroundViolations.put(id, violation + 1);
				} else if (!move.isOnGround() && violation > 0) {
					int decayed = violation / 2;
					if (decayed == 0) invalidGroundViolations.remove(id);
					else invalidGroundViolations.put(id, decayed);
				}
			}
		} else if (packet instanceof ClientboundAnimatePacket animation) {
			int action = animation.getAction();
			if (action == ClientboundAnimatePacket.SWING_MAIN_HAND
					|| action == ClientboundAnimatePacket.SWING_OFF_HAND) {
				swungEntities.add(animation.getId());
			} else if (action == ClientboundAnimatePacket.CRITICAL_HIT
					|| action == ClientboundAnimatePacket.MAGIC_CRITICAL_HIT) {
				crittedEntities.add(animation.getId());
			}
		} else if (packet instanceof ClientboundUpdateAttributesPacket update) {
			attributedEntities.add(update.getEntityId());
		}
	}

	private void handleMatrixPacket(Packet<?> packet) {
		if (!(packet instanceof ClientboundPlayerInfoUpdatePacket update)
				|| !update.actions().contains(ClientboundPlayerInfoUpdatePacket.Action.ADD_PLAYER)) return;
		for (ClientboundPlayerInfoUpdatePacket.Entry entry : update.newEntries()) {
			GameProfile profile = entry.profile();
			if (profile == null || entry.latency() < 2 || !profile.properties().isEmpty()
					|| exactProfileCount(profile) == 1) continue;
			long sameNameDifferentId = knownProfiles.values().stream()
					.filter(other -> other.name().equals(profile.name()) && !other.id().equals(profile.id()))
					.count();
			if (sameNameDifferentId == 1) matrixBots.add(profile.id());
			else matrixSuspects.add(profile.id());
		}
	}

	private void handleIntavePacket(Packet<?> packet, long receivedAt) {
		if (!(packet instanceof ClientboundPlayerInfoUpdatePacket update) || update.actions().isEmpty()) return;
		ClientboundPlayerInfoUpdatePacket.Action first = update.actions().iterator().next();
		if (first == ClientboundPlayerInfoUpdatePacket.Action.ADD_PLAYER) {
			for (ClientboundPlayerInfoUpdatePacket.Entry entry : update.entries()) {
				GameProfile profile = entry.profile();
				if (profile == null || entry.latency() < 2 || exactProfileCount(profile) == 1) continue;
				intaveSuspects.put(profile.id(), new IntaveSuspect(entry.latency(), receivedAt));
			}
		} else if (first == ClientboundPlayerInfoUpdatePacket.Action.UPDATE_LATENCY) {
			for (ClientboundPlayerInfoUpdatePacket.Entry entry : update.entries()) {
				IntaveSuspect suspect = intaveSuspects.remove(entry.profileId());
				if (suspect != null && suspect.originalLatency() - entry.latency() == suspect.originalLatency()
						&& receivedAt - suspect.addedAt() <= INTAVE_LATENCY_WINDOW_MILLIS) {
					intaveBots.add(entry.profileId());
				}
			}
		}
	}

	private void handleHorizonPacket(Packet<?> packet) {
		if (!(packet instanceof ClientboundPlayerInfoUpdatePacket update)
				|| !update.actions().contains(ClientboundPlayerInfoUpdatePacket.Action.ADD_PLAYER)) return;
		// In 26.2 EntryBuilder fills an omitted game mode with DEFAULT_MODE, so
		// null can no longer express Horizon's missing-game-mode evidence. The
		// action set is the authoritative indication that the field was supplied.
		if (update.actions().contains(ClientboundPlayerInfoUpdatePacket.Action.UPDATE_GAME_MODE)) return;
		for (ClientboundPlayerInfoUpdatePacket.Entry entry : update.entries()) {
			horizonBots.add(entry.profileId());
		}
	}

	private boolean globalBot(Player player) {
		if (mc.getConnection() == null) return false;
		UUID id = player.getUUID();
		if (literalNpc.getValue() && !mc.getConnection().getOnlinePlayerIds().contains(id)) return true;
		if (notInTabList.getValue()) {
			boolean listed = mc.getConnection().getListedOnlinePlayers().stream()
					.anyMatch(info -> info.getProfile().id().equals(id));
			if (!listed) return true;
		}
		return false;
	}

	private boolean modeBot(Player player) {
		return switch (activeMode) {
			case Custom -> customBot(player);
			case Matrix -> matrixBots.contains(player.getUUID());
			case IntaveHeavy -> intaveBots.contains(player.getUUID());
			case Horizon -> horizonBots.contains(player.getUUID());
			case Combined -> combinedBot(player);
		};
	}

	private boolean combinedBot(Player player) {
		int detections = 0;
		int enabledFamilies = 0;
		if (combinedCustom.getValue()) enabledFamilies++;
		if (combinedMatrix.getValue()) enabledFamilies++;
		if (combinedIntaveHeavy.getValue()) enabledFamilies++;
		if (combinedHorizon.getValue()) enabledFamilies++;
		if (enabledFamilies == 0) return false;

		if (combinedCustom.getValue() && customBot(player)) detections++;
		if (combinedMatrix.getValue() && matrixBots.contains(player.getUUID())) detections++;
		if (combinedIntaveHeavy.getValue() && intaveBots.contains(player.getUUID())) detections++;
		if (combinedHorizon.getValue() && horizonBots.contains(player.getUUID())) detections++;
		int required = Math.min(requiredDetections.getValueInt(), enabledFamilies);
		return detections >= required;
	}

	private boolean customBot(Player player) {
		int id = player.getId();
		if (invalidGround.getValue()
				&& invalidGroundViolations.getOrDefault(id, 0) >= invalidGroundThreshold.getValueInt()) return true;
		if (alwaysInRadius.getValue() && !observedOutsideRadius.contains(id)) return true;
		if (age.getValue() && player.tickCount < minimumAge.getValueInt()) return true;
		if (armor.getValue() && invalidArmor.contains(id)) return true;
		if (nameValidation.getValue() && invalidName(player.getScoreboardName())) return true;
		if (duplicate.getValue() && duplicateName(player)) return true;
		if (noGameMode.getValue() && noGameMode(player)) return true;
		if (illegalPitch.getValue() && Math.abs(player.getXRot()) > 90.0F) return true;
		if (fakeEntityId.getValue() && (id < 0 || id > MAX_REASONABLE_ENTITY_ID)) return true;
		if (needHit.getValue() && !hitEntities.contains(id)) return true;
		if (illegalHealth.getValue() && mc.player != null && player.getHealth() > mc.player.getMaxHealth()) return true;
		if (swung.getValue() && !swungEntities.contains(id)) return true;
		if (critted.getValue() && !crittedEntities.contains(id)) return true;
		if (attributes.getValue() && !attributedEntities.contains(id)) return true;
		return illegalScale.getValue()
				&& Double.compare(player.getAttributeValue(Attributes.SCALE), 1.0D) != 0;
	}

	private boolean invalidName(String value) {
		if (value == null || value.length() < nameLength.getMinInt() || value.length() > nameLength.getMaxInt()) {
			return true;
		}
		// LiquidBounce intentionally treats selected validators conjunctively.
		return vanillaNames.getValue() && !NameAlphabet.VANILLA.accepts(value)
				|| cyrillicNames.getValue() && !NameAlphabet.CYRILLIC.accepts(value)
				|| cjkNames.getValue() && !NameAlphabet.CJK.accepts(value);
	}

	private boolean duplicateName(Player player) {
		return mc.getConnection() != null && mc.getConnection().getOnlinePlayers().stream()
				.filter(info -> info.getProfile().name().equals(player.getGameProfile().name()))
				.filter(info -> !info.getProfile().id().equals(player.getUUID()))
				.count() == 1;
	}

	private boolean noGameMode(Player player) {
		PlayerInfo info = mc.getConnection() == null ? null : mc.getConnection().getPlayerInfo(player.getUUID());
		return info == null || missingGameModeProfiles.contains(player.getUUID());
	}

	private boolean validArmor(Player player) {
		return helmetRules.allows(player.getItemBySlot(EquipmentSlot.HEAD))
				&& chestRules.allows(player.getItemBySlot(EquipmentSlot.CHEST))
				&& leggingsRules.allows(player.getItemBySlot(EquipmentSlot.LEGS))
				&& bootsRules.allows(player.getItemBySlot(EquipmentSlot.FEET));
	}

	private void pruneEntityState() {
		if (localTick % 40 != 0 || mc.level == null) return;
		Set<Integer> live = new HashSet<>();
		for (Player player : mc.level.players()) live.add(player.getId());
		invalidGroundViolations.keySet().retainAll(live);
		observedOutsideRadius.retainAll(live);
		invalidArmor.retainAll(live);
		hitEntities.retainAll(live);
		swungEntities.retainAll(live);
		crittedEntities.retainAll(live);
		attributedEntities.retainAll(live);
	}

	private void removeEntityState(int entityId) {
		Entity entity = mc.level == null ? null : mc.level.getEntity(entityId);
		invalidGroundViolations.remove(entityId);
		observedOutsideRadius.remove(entityId);
		invalidArmor.remove(entityId);
		hitEntities.remove(entityId);
		swungEntities.remove(entityId);
		crittedEntities.remove(entityId);
		attributedEntities.remove(entityId);
		if (entity instanceof Player player) removeProfileState(player.getUUID());
	}

	private void removeProfileState(UUID id) {
		missingGameModeProfiles.remove(id);
		matrixBots.remove(id);
		matrixSuspects.remove(id);
		matrixArmorChecks.remove(id);
		intaveBots.remove(id);
		intaveSuspects.remove(id);
		horizonBots.remove(id);
	}

	private void resetAllState() {
		localTick = 0;
		resetModeState();
		knownProfiles.clear();
		profilesSeeded = false;
	}

	private void resetModeState() {
		invalidGroundViolations.clear();
		observedOutsideRadius.clear();
		invalidArmor.clear();
		hitEntities.clear();
		swungEntities.clear();
		crittedEntities.clear();
		attributedEntities.clear();
		missingGameModeProfiles.clear();
		matrixBots.clear();
		matrixSuspects.clear();
		matrixArmorChecks.clear();
		intaveSuspects.clear();
		intaveBots.clear();
		horizonBots.clear();
	}

	private Player playerByUuid(UUID id) {
		if (mc.level == null) return null;
		for (Player player : mc.level.players()) if (player.getUUID().equals(id)) return player;
		return null;
	}

	private long exactProfileCount(GameProfile profile) {
		return knownProfiles.values().stream()
				.filter(other -> other.id().equals(profile.id()) && other.name().equals(profile.name()))
				.count();
	}

	private void seedKnownProfiles() {
		knownProfiles.clear();
		if (mc.getConnection() == null) {
			profilesSeeded = false;
			return;
		}
		for (PlayerInfo info : mc.getConnection().getOnlinePlayers()) {
			GameProfile profile = info.getProfile();
			if (profile != null) knownProfiles.put(profile.id(), profile);
		}
		profilesSeeded = true;
	}

	private static boolean profilePropertiesEmpty(Player player) {
		return player.getGameProfile().properties().isEmpty();
	}

	private static List<ItemStack> snapshotArmor(Player player) {
		return List.of(
				player.getItemBySlot(EquipmentSlot.FEET).copy(),
				player.getItemBySlot(EquipmentSlot.LEGS).copy(),
				player.getItemBySlot(EquipmentSlot.CHEST).copy(),
				player.getItemBySlot(EquipmentSlot.HEAD).copy());
	}

	private static boolean armorChanged(List<ItemStack> previous, Player player) {
		List<ItemStack> current = snapshotArmor(player);
		for (int index = 0; index < current.size(); index++) {
			if (!ItemStack.matches(previous.get(index), current.get(index))) return true;
		}
		return false;
	}

	private static boolean fullyArmored(Player player) {
		return player.getItemBySlot(EquipmentSlot.FEET).is(ItemTags.FOOT_ARMOR)
				&& player.getItemBySlot(EquipmentSlot.LEGS).is(ItemTags.LEG_ARMOR)
				&& player.getItemBySlot(EquipmentSlot.CHEST).is(ItemTags.CHEST_ARMOR)
				&& player.getItemBySlot(EquipmentSlot.HEAD).is(ItemTags.HEAD_ARMOR);
	}

	private static boolean fullyArmoredAndEnchanted(Player player) {
		if (!fullyArmored(player)) return false;
		return player.getItemBySlot(EquipmentSlot.FEET).isEnchanted()
				&& player.getItemBySlot(EquipmentSlot.LEGS).isEnchanted()
				&& player.getItemBySlot(EquipmentSlot.CHEST).isEnchanted()
				&& player.getItemBySlot(EquipmentSlot.HEAD).isEnchanted();
	}

	private BooleanSetting customBoolean(String name, boolean defaultValue) {
		return new BooleanSetting(name, defaultValue).visibleWhen(this::customSettingsVisible);
	}

	private boolean customSettingsVisible() {
		return mode.isMode(Mode.Custom) || mode.isMode(Mode.Combined) && combinedCustom.getValue();
	}

	private boolean isCombined() {
		return mode.isMode(Mode.Combined);
	}

	private static AntiBot enabledInstance() {
		AntiBot module = instance;
		return module != null && module.isEnabled() && !module.isClientDisabled() ? module : null;
	}

	private static long monotonicMillis() {
		return System.nanoTime() / 1_000_000L;
	}

	public enum Mode { Custom, Matrix, IntaveHeavy, Horizon, Combined }

	private enum NameAlphabet {
		VANILLA {
			@Override boolean acceptsCodePoint(int codePoint) {
				return codePoint == '_' || codePoint >= '0' && codePoint <= '9'
						|| codePoint >= 'A' && codePoint <= 'Z' || codePoint >= 'a' && codePoint <= 'z';
			}
		},
		CYRILLIC {
			@Override boolean acceptsCodePoint(int codePoint) { return codePoint >= 0x0400 && codePoint <= 0x052F; }
		},
		CJK {
			@Override boolean acceptsCodePoint(int codePoint) { return codePoint >= 0x4E00 && codePoint <= 0x9FA5; }
		};

		abstract boolean acceptsCodePoint(int codePoint);

		boolean accepts(String value) {
			return value.codePoints().allMatch(this::acceptsCodePoint);
		}
	}

	private enum ArmorKind { NOTHING, LEATHER, CHAIN, IRON, GOLD, DIAMOND, NETHERITE, TURTLE, PUMPKIN, SKULL, ELYTRA, UNKNOWN }

	private final class ArmorSlotRules {
		private final String prefix;
		private final EquipmentSlot slot;
		private final BooleanSetting nothing;
		private final BooleanSetting leather;
		private final BooleanSetting chain;
		private final BooleanSetting iron;
		private final BooleanSetting gold;
		private final BooleanSetting diamond;
		private final BooleanSetting netherite;
		private final BooleanSetting turtle;
		private final BooleanSetting pumpkin;
		private final BooleanSetting skull;
		private final BooleanSetting elytra;

		private ArmorSlotRules(String prefix, EquipmentSlot slot, boolean headExtras, boolean chestExtras) {
			this.prefix = prefix;
			this.slot = slot;
			nothing = armorChoice("Nothing", true);
			leather = armorChoice("Leather", false);
			chain = armorChoice("Chain", false);
			iron = armorChoice("Iron", false);
			gold = armorChoice("Gold", false);
			diamond = armorChoice("Diamond", false);
			netherite = armorChoice("Netherite", false);
			turtle = headExtras ? armorChoice("Turtle Scute", false) : null;
			pumpkin = headExtras ? armorChoice("Pumpkin", false) : null;
			skull = headExtras ? armorChoice("Skull", false) : null;
			elytra = chestExtras ? armorChoice("Elytra", false) : null;
		}

		private BooleanSetting armorChoice(String suffix, boolean defaultValue) {
			return new BooleanSetting(prefix + " " + suffix, defaultValue)
					.visibleWhen(() -> customSettingsVisible() && armor.getValue());
		}

		private void addSettings() {
			AntiBot.this.addSettings(nothing, leather, chain, iron, gold, diamond, netherite);
			if (turtle != null) AntiBot.this.addSettings(turtle, pumpkin, skull);
			if (elytra != null) AntiBot.this.addSettings(elytra);
		}

		private boolean allows(ItemStack stack) {
			EnumSet<ArmorKind> allowed = EnumSet.noneOf(ArmorKind.class);
			if (nothing.getValue()) allowed.add(ArmorKind.NOTHING);
			if (leather.getValue()) allowed.add(ArmorKind.LEATHER);
			if (chain.getValue()) allowed.add(ArmorKind.CHAIN);
			if (iron.getValue()) allowed.add(ArmorKind.IRON);
			if (gold.getValue()) allowed.add(ArmorKind.GOLD);
			if (diamond.getValue()) allowed.add(ArmorKind.DIAMOND);
			if (netherite.getValue()) allowed.add(ArmorKind.NETHERITE);
			if (turtle != null && turtle.getValue()) allowed.add(ArmorKind.TURTLE);
			if (pumpkin != null && pumpkin.getValue()) allowed.add(ArmorKind.PUMPKIN);
			if (skull != null && skull.getValue()) allowed.add(ArmorKind.SKULL);
			if (elytra != null && elytra.getValue()) allowed.add(ArmorKind.ELYTRA);
			return allowed.isEmpty() || allowed.contains(classifyArmor(stack, slot));
		}
	}

	private static ArmorKind classifyArmor(ItemStack stack, EquipmentSlot slot) {
		if (stack == null || stack.isEmpty()) return ArmorKind.NOTHING;
		Item item = stack.getItem();
		if (item == armorItem(slot, Items.LEATHER_HELMET, Items.LEATHER_CHESTPLATE, Items.LEATHER_LEGGINGS, Items.LEATHER_BOOTS)) return ArmorKind.LEATHER;
		if (item == armorItem(slot, Items.CHAINMAIL_HELMET, Items.CHAINMAIL_CHESTPLATE, Items.CHAINMAIL_LEGGINGS, Items.CHAINMAIL_BOOTS)) return ArmorKind.CHAIN;
		if (item == armorItem(slot, Items.IRON_HELMET, Items.IRON_CHESTPLATE, Items.IRON_LEGGINGS, Items.IRON_BOOTS)) return ArmorKind.IRON;
		if (item == armorItem(slot, Items.GOLDEN_HELMET, Items.GOLDEN_CHESTPLATE, Items.GOLDEN_LEGGINGS, Items.GOLDEN_BOOTS)) return ArmorKind.GOLD;
		if (item == armorItem(slot, Items.DIAMOND_HELMET, Items.DIAMOND_CHESTPLATE, Items.DIAMOND_LEGGINGS, Items.DIAMOND_BOOTS)) return ArmorKind.DIAMOND;
		if (item == armorItem(slot, Items.NETHERITE_HELMET, Items.NETHERITE_CHESTPLATE, Items.NETHERITE_LEGGINGS, Items.NETHERITE_BOOTS)) return ArmorKind.NETHERITE;
		if (slot == EquipmentSlot.HEAD && item == Items.TURTLE_HELMET) return ArmorKind.TURTLE;
		if (slot == EquipmentSlot.HEAD && item == Items.CARVED_PUMPKIN) return ArmorKind.PUMPKIN;
		if (slot == EquipmentSlot.HEAD && stack.is(ItemTags.SKULLS)) return ArmorKind.SKULL;
		if (slot == EquipmentSlot.CHEST && stack.has(DataComponents.GLIDER)) return ArmorKind.ELYTRA;
		return ArmorKind.UNKNOWN;
	}

	private static Item armorItem(EquipmentSlot slot, Item head, Item chest, Item legs, Item feet) {
		return switch (slot) {
			case HEAD -> head;
			case CHEST -> chest;
			case LEGS -> legs;
			case FEET -> feet;
			default -> null;
		};
	}

	private record MatrixArmorCheck(List<ItemStack> armor, int dueTick) {}
	private record IntaveSuspect(int originalLatency, long addedAt) {}
}
