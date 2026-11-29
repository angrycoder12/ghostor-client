package dev.lvstrng.argon.world;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.lvstrng.argon.Argon;
import java.io.IOException;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Duration;
import java.util.Comparator;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;

/**
 * Bounded store shared by world-intelligence modules. Minecraft objects are not
 * retained, so discoveries remain safe when chunks and worlds unload.
 */
public final class WorldDiscoveryDatabase {
	private static final int FORMAT_VERSION = 1;
	private static final long SAVE_INTERVAL_MS = Duration.ofSeconds(5).toMillis();
	private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
	private static final WorldDiscoveryDatabase INSTANCE = new WorldDiscoveryDatabase();

	private final Path path = FabricLoader.getInstance().getConfigDir()
			.resolve("ghostor").resolve("world-discoveries.json");
	private final LinkedHashMap<String, Entry> entries = new LinkedHashMap<>();
	private boolean loaded;
	private boolean dirty;
	private long lastSave;

	private WorldDiscoveryDatabase() {}

	public static WorldDiscoveryDatabase get() {
		INSTANCE.ensureLoaded();
		return INSTANCE;
	}

	public synchronized Entry upsertNearby(Kind kind, BlockPos pos, int mergeRadius,
			boolean persistent, Map<String, Integer> values, int maximumEntries) {
		return upsertNearby(kind, pos, mergeRadius, persistent, values, maximumEntries, true);
	}

	public synchronized Entry replaceNearby(Kind kind, BlockPos pos, int mergeRadius,
			boolean persistent, Map<String, Integer> values, int maximumEntries) {
		return upsertNearby(kind, pos, mergeRadius, persistent, values, maximumEntries, false);
	}

	private Entry upsertNearby(Kind kind, BlockPos pos, int mergeRadius,
			boolean persistent, Map<String, Integer> values, int maximumEntries, boolean accumulateValues) {
		String world = currentWorldId();
		String dimension = currentDimensionId();
		if (world == null || dimension == null) return null;

		long now = System.currentTimeMillis();
		double radiusSq = (double) Math.max(0, mergeRadius) * Math.max(0, mergeRadius);
		Entry nearest = null;
		double nearestSq = Double.MAX_VALUE;
		for (Entry entry : entries.values()) {
			if (entry.kind != kind || !entry.world.equals(world) || !entry.dimension.equals(dimension)) continue;
			double distanceSq = entry.distanceSquared(pos);
			if (distanceSq <= radiusSq && distanceSq < nearestSq) {
				nearest = entry;
				nearestSq = distanceSq;
			}
		}

		if (nearest == null) {
			nearest = new Entry(UUID.randomUUID().toString(), world, dimension, kind,
					pos.getX(), pos.getY(), pos.getZ(), now, now, 1, persistent,
					values == null ? Map.of() : values);
			entries.put(nearest.id, nearest);
		} else {
			nearest.lastSeen = now;
			nearest.count++;
			nearest.persistent |= persistent;
			if (values != null && accumulateValues) {
				for (Map.Entry<String, Integer> value : values.entrySet())
					nearest.values.merge(value.getKey(), value.getValue(), Integer::sum);
			} else if (values != null) nearest.values = new HashMap<>(values);
		}
		dirty |= nearest.persistent;
		trim(kind, Math.max(1, maximumEntries));
		return nearest.copy();
	}

	public synchronized Entry putExact(Kind kind, BlockPos pos, boolean persistent,
			Map<String, Integer> values, int maximumEntries) {
		String world = currentWorldId();
		String dimension = currentDimensionId();
		if (world == null || dimension == null) return null;
		for (Entry entry : entries.values()) {
			if (entry.kind == kind && entry.world.equals(world) && entry.dimension.equals(dimension)
					&& entry.x == pos.getX() && entry.y == pos.getY() && entry.z == pos.getZ()) {
				entry.lastSeen = System.currentTimeMillis();
				entry.count++;
				entry.persistent |= persistent;
				if (values != null) entry.values = new HashMap<>(values);
				dirty |= entry.persistent;
				return entry.copy();
			}
		}
		return upsertNearby(kind, pos, 0, persistent, values, maximumEntries);
	}

	public synchronized void removeExact(EnumSet<Kind> kinds, BlockPos pos) {
		String world = currentWorldId();
		String dimension = currentDimensionId();
		if (world == null || dimension == null) return;
		entries.values().removeIf(entry -> {
			boolean remove = kinds.contains(entry.kind) && entry.world.equals(world)
					&& entry.dimension.equals(dimension) && entry.x == pos.getX()
					&& entry.y == pos.getY() && entry.z == pos.getZ();
			if (remove && entry.persistent) dirty = true;
			return remove;
		});
	}

	public synchronized List<Entry> currentEntries(Kind... kinds) {
		String world = currentWorldId();
		String dimension = currentDimensionId();
		if (world == null || dimension == null) return List.of();
		EnumSet<Kind> selected = kinds.length == 0 ? EnumSet.allOf(Kind.class)
				: EnumSet.copyOf(List.of(kinds));
		return entries.values().stream()
				.filter(entry -> selected.contains(entry.kind))
				.filter(entry -> entry.world.equals(world) && entry.dimension.equals(dimension))
				.map(Entry::copy)
				.toList();
	}

	public synchronized void clearTemporary(Kind... kinds) {
		EnumSet<Kind> selected = kinds.length == 0 ? EnumSet.allOf(Kind.class)
				: EnumSet.copyOf(List.of(kinds));
		entries.values().removeIf(entry -> !entry.persistent && selected.contains(entry.kind));
	}

	public synchronized void clearCurrent(Kind... kinds) {
		String world = currentWorldId();
		String dimension = currentDimensionId();
		if (world == null || dimension == null) return;
		EnumSet<Kind> selected = kinds.length == 0 ? EnumSet.allOf(Kind.class)
				: EnumSet.copyOf(List.of(kinds));
		entries.values().removeIf(entry -> {
			boolean remove = selected.contains(entry.kind) && entry.world.equals(world)
					&& entry.dimension.equals(dimension);
			if (remove && entry.persistent) dirty = true;
			return remove;
		});
	}

	public synchronized void expireTemporary(Kind kind, long oldestAllowed) {
		entries.values().removeIf(entry -> entry.kind == kind && !entry.persistent
				&& entry.lastSeen < oldestAllowed);
	}

	public synchronized void flushIfDue() {
		if (dirty && System.currentTimeMillis() - lastSave >= SAVE_INTERVAL_MS) save();
	}

	public synchronized void flushNow() {
		if (dirty) save();
	}

	private void trim(Kind kind, int maximumEntries) {
		List<Entry> matching = entries.values().stream().filter(entry -> entry.kind == kind)
				.sorted(Comparator.comparingLong(entry -> entry.lastSeen)).toList();
		int remove = matching.size() - maximumEntries;
		for (int index = 0; index < remove; index++) {
			Entry entry = matching.get(index);
			entries.remove(entry.id);
			dirty |= entry.persistent;
		}
	}

	private synchronized void ensureLoaded() {
		if (loaded) return;
		loaded = true;
		if (!Files.isRegularFile(path)) return;
		try {
			JsonObject root = JsonParser.parseString(Files.readString(path)).getAsJsonObject();
			if (root.get("version").getAsInt() != FORMAT_VERSION) return;
			for (JsonElement element : root.getAsJsonArray("entries")) {
				Entry entry = fromJson(element.getAsJsonObject());
				if (entry != null && entry.persistent) entries.put(entry.id, entry);
			}
		} catch (Exception ignored) {
			entries.clear();
		}
	}

	private void save() {
		try {
			Files.createDirectories(path.getParent());
			JsonObject root = new JsonObject();
			root.addProperty("version", FORMAT_VERSION);
			JsonArray array = new JsonArray();
			entries.values().stream().filter(entry -> entry.persistent)
					.forEach(entry -> array.add(toJson(entry)));
			root.add("entries", array);
			Path temporary = path.resolveSibling(path.getFileName() + ".tmp");
			Files.writeString(temporary, GSON.toJson(root));
			try {
				Files.move(temporary, path, StandardCopyOption.REPLACE_EXISTING,
						StandardCopyOption.ATOMIC_MOVE);
			} catch (AtomicMoveNotSupportedException ignored) {
				Files.move(temporary, path, StandardCopyOption.REPLACE_EXISTING);
			}
			dirty = false;
			lastSave = System.currentTimeMillis();
		} catch (IOException ignored) {
			// Discoveries remain available for this session when persistence fails.
		}
	}

	private static JsonObject toJson(Entry entry) {
		JsonObject json = new JsonObject();
		json.addProperty("id", entry.id);
		json.addProperty("world", entry.world);
		json.addProperty("dimension", entry.dimension);
		json.addProperty("kind", entry.kind.name());
		json.addProperty("x", entry.x);
		json.addProperty("y", entry.y);
		json.addProperty("z", entry.z);
		json.addProperty("firstSeen", entry.firstSeen);
		json.addProperty("lastSeen", entry.lastSeen);
		json.addProperty("count", entry.count);
		json.addProperty("persistent", entry.persistent);
		JsonObject values = new JsonObject();
		entry.values.forEach(values::addProperty);
		json.add("values", values);
		return json;
	}

	private static Entry fromJson(JsonObject json) {
		try {
			Map<String, Integer> values = new HashMap<>();
			if (json.has("values")) json.getAsJsonObject("values").entrySet()
					.forEach(value -> values.put(value.getKey(), value.getValue().getAsInt()));
			return new Entry(json.get("id").getAsString(), json.get("world").getAsString(),
					json.get("dimension").getAsString(), Kind.valueOf(json.get("kind").getAsString()),
					json.get("x").getAsInt(), json.get("y").getAsInt(), json.get("z").getAsInt(),
					json.get("firstSeen").getAsLong(), json.get("lastSeen").getAsLong(),
					json.get("count").getAsInt(), json.get("persistent").getAsBoolean(), values);
		} catch (Exception ignored) {
			return null;
		}
	}

	public static String currentWorldId() {
		Minecraft client = Argon.mc;
		if (client == null || client.level == null) return null;
		if (client.getCurrentServer() != null && client.getCurrentServer().ip != null)
			return "server:" + client.getCurrentServer().ip.toLowerCase();
		if (client.getSingleplayerServer() != null)
			return "singleplayer:" + client.getSingleplayerServer().getWorldData().getLevelName();
		return "local:unknown";
	}

	public static String currentDimensionId() {
		Minecraft client = Argon.mc;
		return client == null || client.level == null ? null : client.level.dimension().identifier().toString();
	}

	public enum Kind {
		SOUND,
		NEW_CHUNK,
		OLD_CHUNK,
		UNKNOWN_CHUNK,
		STASH,
		PORTAL,
		SUSPICIOUS_ACTIVITY
	}

	public static final class Entry {
		private final String id;
		private final String world;
		private final String dimension;
		private final Kind kind;
		private final int x;
		private final int y;
		private final int z;
		private final long firstSeen;
		private long lastSeen;
		private int count;
		private boolean persistent;
		private Map<String, Integer> values;

		private Entry(String id, String world, String dimension, Kind kind, int x, int y, int z,
				long firstSeen, long lastSeen, int count, boolean persistent, Map<String, Integer> values) {
			this.id = Objects.requireNonNull(id);
			this.world = Objects.requireNonNull(world);
			this.dimension = Objects.requireNonNull(dimension);
			this.kind = Objects.requireNonNull(kind);
			this.x = x;
			this.y = y;
			this.z = z;
			this.firstSeen = firstSeen;
			this.lastSeen = lastSeen;
			this.count = count;
			this.persistent = persistent;
			this.values = new HashMap<>(values);
		}

		private Entry copy() {
			return new Entry(id, world, dimension, kind, x, y, z, firstSeen, lastSeen,
					count, persistent, values);
		}

		private double distanceSquared(BlockPos pos) {
			double dx = x - pos.getX();
			double dy = y - pos.getY();
			double dz = z - pos.getZ();
			return dx * dx + dy * dy + dz * dz;
		}

		public String id() { return id; }
		public String world() { return world; }
		public String dimension() { return dimension; }
		public Kind kind() { return kind; }
		public BlockPos pos() { return new BlockPos(x, y, z); }
		public long firstSeen() { return firstSeen; }
		public long lastSeen() { return lastSeen; }
		public int count() { return count; }
		public boolean persistent() { return persistent; }
		public Map<String, Integer> values() { return Map.copyOf(values); }
	}
}
