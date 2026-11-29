package dev.lvstrng.argon.managers;

import com.google.gson.Gson;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.mojang.logging.LogUtils;
import dev.lvstrng.argon.Argon;
import dev.lvstrng.argon.module.Module;
import dev.lvstrng.argon.module.modules.client.SelfDestruct;
import dev.lvstrng.argon.module.modules.misc.ClientSpoof;
import dev.lvstrng.argon.module.setting.*;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import org.slf4j.Logger;

public final class ProfileManager {
	private static final Logger LOGGER = LogUtils.getLogger();
	private static final Map<String, List<String>> LEGACY_SETTING_NAMES = Map.ofEntries(
			Map.entry("AnchorMacro", Arrays.asList("While Use", "Stop on Kill", null, "Place Chance",
					"Switch Delay", "Switch Chance", "Glowstone Delay", "Glowstone Chance",
					"Explode Delay", "Explode Chance", "Explode Slot", "Only Own", "Only Charge", "Keybind")),
			Map.entry("AutoCrystal", Arrays.asList("Activate Key", "Place Delay", "Break Delay",
					"Place Chance", "Break Chance", "Stop on Kill", "Fake Punch", null,
					"Damage Tick", "Anti-Weakness", "Particle Chance", "Keybind")),
			Map.entry("AutoHitCrystal", Arrays.asList("Activate Key", "Check Place", "Switch Delay",
					"Switch Chance", "Place Delay", "Place Chance", "Work With Totem",
					"Work With Crystal", null, "Sword Swap", "Keybind")),
			Map.entry("ShieldDisabler", Arrays.asList("Switch Delay", "Hit Delay", "Switch Back",
					"Stun", null, "Hold Axe", "Keybind")),
			Map.entry("TriggerBot", Arrays.asList("Work In Screen", "While Use", "On Left Click",
					"All Items", "Sword Delay", "Axe Delay", "Check Shield", "While Ascending",
					"Same Player", "Only Crit Sword", "Only Crit Axe", "Swing Hand", null,
					"Stray Bypass", "All Entities", "Use Shield", "Shield Time", "Keybind")),
			Map.entry("AutoClicker", Arrays.asList("Only Weapon", "On Click", "Delay", "Chance",
					"Actions", "Keybind")),
			Map.entry("AutoXP", Arrays.asList("Delay", "Chance", null, "Keybind")),
			Map.entry("StorageEsp", Arrays.asList(null, "Alpha", "Tracers", "Keybind")),
			// The old Crow detector settings have no equivalent in the current
			// LiquidBounce-style implementation; only its module key is portable.
			Map.entry("AntiBot", Arrays.asList(null, null, null, null, "Keybind")));
	private final Gson g = new Gson();
	private Path profileFolderPath;
	private Path profilePath;
	private static final String FOLDER_NAME = "UJHfsGGjbPfVZ";
	private final Path folder;
	private JsonObject profile;

	public ProfileManager() {
		String base = System.getProperty("os.name", "").toLowerCase().contains("win")
				? System.getProperty("java.io.tmpdir")
				: System.getProperty("user.home");
		folder = Paths.get(base, FOLDER_NAME);
		profileFolderPath = folder;
		profilePath = profileFolderPath.resolve("a.json");
	}

	public void loadProfile() {
		try {
			Path source = locateLegacyProfile();
			if (source == null) return;
			profilePath = source;
			profile = g.fromJson(Files.readString(source), JsonObject.class);
			if (profile == null) return;

			List<Module> modules = Argon.INSTANCE.getModuleManager().getModules();
			for (int moduleIndex = 0; moduleIndex < modules.size(); moduleIndex++) {
				Module module = modules.get(moduleIndex);
				JsonElement moduleJson = profile.get(String.valueOf(moduleIndex));
				if (moduleJson == null || !moduleJson.isJsonObject()) continue;
				JsonObject moduleConfig = moduleJson.getAsJsonObject();

				JsonElement enabledJson = moduleConfig.get("enabled");
				if (enabledJson != null && enabledJson.isJsonPrimitive()
						&& enabledJson.getAsJsonPrimitive().isBoolean()) {
					applyEnabledState(module, enabledJson.getAsBoolean());
				}

				List<String> legacyNames = LEGACY_SETTING_NAMES.get(module.getClass().getSimpleName());
				if (legacyNames == null) {
					for (int settingIndex = 0; settingIndex < module.getSettings().size(); settingIndex++) {
						applyLegacySetting(module, module.getSettings().get(settingIndex),
								moduleConfig.get(String.valueOf(settingIndex)));
					}
				} else {
					for (int settingIndex = 0; settingIndex < legacyNames.size(); settingIndex++) {
						String name = legacyNames.get(settingIndex);
						if (name == null) continue;
						Setting<?> setting = findSetting(module, name);
						applyLegacySetting(module, setting, moduleConfig.get(String.valueOf(settingIndex)));
					}
				}
			}
		} catch (Exception exception) {
			LOGGER.warn("Could not import Ghostor's legacy profile", exception);
		}
	}

	private Path locateLegacyProfile() {
		if (Files.isRegularFile(profilePath)) return profilePath;
		Path historicalTempPath = Paths.get(System.getProperty("java.io.tmpdir"), FOLDER_NAME, "a.json");
		return Files.isRegularFile(historicalTempPath) ? historicalTempPath : null;
	}

	private Setting<?> findSetting(Module module, String name) {
		for (Setting<?> setting : module.getSettings()) {
			if (setting.getName() != null && name.equals(setting.getName().toString())) return setting;
		}
		return null;
	}

	private void applyLegacySetting(Module module, Setting<?> setting, JsonElement value) {
		if (setting == null || value == null) return;
		try {
			if (setting instanceof BooleanSetting booleanSetting && value.isJsonPrimitive()
					&& value.getAsJsonPrimitive().isBoolean()) {
				booleanSetting.setValue(value.getAsBoolean());
			} else if (setting instanceof ModeSetting<?> modeSetting && value.isJsonPrimitive()
					&& value.getAsJsonPrimitive().isNumber()) {
				modeSetting.setModeIndex(value.getAsInt());
			} else if (setting instanceof NumberSetting numberSetting && value.isJsonPrimitive()
					&& value.getAsJsonPrimitive().isNumber()) {
				numberSetting.setValue(value.getAsDouble());
			} else if (setting instanceof KeybindSetting keybindSetting && value.isJsonPrimitive()
					&& value.getAsJsonPrimitive().isNumber()) {
				int key = value.getAsInt();
				keybindSetting.setKey(key);
				if (keybindSetting.isModuleKey()) module.setKey(key);
			} else if (setting instanceof StringSetting stringSetting && value.isJsonPrimitive()
					&& value.getAsJsonPrimitive().isString()) {
				stringSetting.setValue(value.getAsString());
			} else if (setting instanceof MinMaxSetting minMaxSetting && value.isJsonObject()) {
				JsonObject range = value.getAsJsonObject();
				if (range.has("1") && range.has("2")) {
					minMaxSetting.setMinValue(range.get("1").getAsDouble());
					minMaxSetting.setMaxValue(range.get("2").getAsDouble());
				}
			} else if (setting instanceof ColorSetting colorSetting && value.isJsonPrimitive()
					&& value.getAsJsonPrimitive().isNumber()) {
				colorSetting.setArgb(value.getAsInt());
			}
		} catch (RuntimeException exception) {
			LOGGER.debug("Skipping malformed legacy setting {} for {}", setting.getName(), module.getName(), exception);
		}
	}

	private void applyEnabledState(Module module, boolean enabled) {
		// Most Ghostor modules default off, so the legacy loader only had to apply
		// true values. Client Spoof intentionally defaults on and therefore must also
		// consume a saved false value instead of re-enabling on every startup.
		if (module instanceof SelfDestruct) return;
		if (enabled || module instanceof ClientSpoof) module.setEnabled(enabled);
	}

	public void saveProfile() {
		try {
			if (!System.getProperty("os.name").toLowerCase().contains("win")) {
				profileFolderPath = folder;
				profilePath = profileFolderPath.resolve("a.json");
				Files.createDirectories(profileFolderPath);
				profile = new JsonObject();

				for (Module module : Argon.INSTANCE.getModuleManager().getModules()) {
					JsonObject moduleConfig = new JsonObject();

					moduleConfig.addProperty("enabled", module.isEnabled());
					for (Setting<?> setting : module.getSettings()) {
						if (setting instanceof BooleanSetting booleanSetting) {
							moduleConfig.addProperty(String.valueOf(module.getSettings().indexOf(setting)), booleanSetting.getValue());
						} else if (setting instanceof ModeSetting<?> modeSetting) {
							moduleConfig.addProperty(String.valueOf(module.getSettings().indexOf(setting)), modeSetting.getModeIndex());
						} else if (setting instanceof NumberSetting numberSetting) {
							moduleConfig.addProperty(String.valueOf(module.getSettings().indexOf(setting)), numberSetting.getValue());
						} else if (setting instanceof KeybindSetting keybindSetting) {
							moduleConfig.addProperty(String.valueOf(module.getSettings().indexOf(setting)), keybindSetting.getKey());
						} else if (setting instanceof StringSetting stringSetting) {
							moduleConfig.addProperty(String.valueOf(module.getSettings().indexOf(setting)), stringSetting.getValue());
						} else if (setting instanceof MinMaxSetting minMaxSetting) {
							JsonObject minMaxObject = new JsonObject();
							minMaxObject.addProperty("1", minMaxSetting.getMinValue());
							minMaxObject.addProperty("2", minMaxSetting.getMaxValue());

							moduleConfig.add(String.valueOf(module.getSettings().indexOf(setting)), minMaxObject);
						} else if (setting instanceof ColorSetting colorSetting) {
							moduleConfig.addProperty(String.valueOf(module.getSettings().indexOf(setting)), colorSetting.getArgb());
						}
					}

					profile.add(String.valueOf(Argon.INSTANCE.getModuleManager().getModules().indexOf(module)), moduleConfig);
				}
				Files.writeString(profilePath, g.toJson(profile));
			} else {
				Files.createDirectories(profileFolderPath);
				profile = new JsonObject();

				for (Module module : Argon.INSTANCE.getModuleManager().getModules()) {
					JsonObject moduleConfig = new JsonObject();

					moduleConfig.addProperty("enabled", module.isEnabled());
					for (Setting<?> setting : module.getSettings()) {
						if (setting instanceof BooleanSetting booleanSetting) {
							moduleConfig.addProperty(String.valueOf(module.getSettings().indexOf(setting)), booleanSetting.getValue());
						} else if (setting instanceof ModeSetting<?> modeSetting) {
							moduleConfig.addProperty(String.valueOf(module.getSettings().indexOf(setting)), modeSetting.getModeIndex());
						} else if (setting instanceof NumberSetting numberSetting) {
							moduleConfig.addProperty(String.valueOf(module.getSettings().indexOf(setting)), numberSetting.getValue());
						} else if (setting instanceof KeybindSetting keybindSetting) {
							moduleConfig.addProperty(String.valueOf(module.getSettings().indexOf(setting)), keybindSetting.getKey());
						} else if (setting instanceof StringSetting stringSetting) {
							moduleConfig.addProperty(String.valueOf(module.getSettings().indexOf(setting)), stringSetting.getValue());
						} else if (setting instanceof MinMaxSetting minMaxSetting) {
							JsonObject minMaxObject = new JsonObject();
							minMaxObject.addProperty("1", minMaxSetting.getMinValue());
							minMaxObject.addProperty("2", minMaxSetting.getMaxValue());

							moduleConfig.add(String.valueOf(module.getSettings().indexOf(setting)), minMaxObject);
						} else if (setting instanceof ColorSetting colorSetting) {
							moduleConfig.addProperty(String.valueOf(module.getSettings().indexOf(setting)), colorSetting.getArgb());
						}
					}

					profile.add(String.valueOf(Argon.INSTANCE.getModuleManager().getModules().indexOf(module)), moduleConfig);
				}
				Files.writeString(profilePath, g.toJson(profile));
			}
		} catch (Exception ignored) {
		}
	}
}
