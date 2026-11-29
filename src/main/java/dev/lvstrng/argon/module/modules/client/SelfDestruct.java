package dev.lvstrng.argon.module.modules.client;

import com.mojang.logging.LogUtils;
import dev.lvstrng.argon.Argon;
import dev.lvstrng.argon.config.ConfigManager;
import dev.lvstrng.argon.gui.ClickGui;
import dev.lvstrng.argon.module.Category;
import dev.lvstrng.argon.module.Module;
import dev.lvstrng.argon.module.setting.*;
import dev.lvstrng.argon.utils.EncryptedString;
import dev.lvstrng.argon.utils.Utils;

import java.io.File;
import org.slf4j.Logger;

@SuppressWarnings("all")
public final class SelfDestruct extends Module {
	public static boolean destruct = false;
	private static final Logger LOGGER = LogUtils.getLogger();
	private static final String DEFAULT_REPLACEMENT_URL =
			"https://cdn.modrinth.com/data/5ZwdcRci/versions/pMWERcSu/ImmediatelyFast-Fabric-1.16.5%2B26.2.jar";
	private static final String DEFAULT_REPLACEMENT_SHA1 = "0286260261591fe77ba0d332d5d5a2d2e868c2c6";

	private final BooleanSetting replaceMod = new BooleanSetting(EncryptedString.of("Replace Mod"), true)
			.setDescription(EncryptedString.of("Repalces the mod with the original JAR file of the ImmediatelyFast mod"));

	private final BooleanSetting saveLastModified = new BooleanSetting(EncryptedString.of("Save Last Modified"), true)
			.setDescription(EncryptedString.of("Saves the last modified date after self destruct"));

	private final StringSetting downloadURL = new StringSetting(EncryptedString.of("Replace URL"), DEFAULT_REPLACEMENT_URL);

	public SelfDestruct() {
		super(EncryptedString.of("Self Destruct"),
				EncryptedString.of("Removes the client from your game |Credits to lwes for deletion|"),
				-1,
				Category.CLIENT);
		addSettings(replaceMod, saveLastModified, downloadURL);
	}

	@Override
	public void onEnable() {
		boolean shouldReplace = replaceMod.getValue();
		boolean shouldPreserveTimestamp = saveLastModified.getValue();
		String replacementUrl = downloadURL.getValue();
		long preservedTimestamp = Argon.INSTANCE.lastModified;
		boolean replacementScheduled = false;

		destruct = true;

		Argon.INSTANCE.getModuleManager().getModule(ClickGUI.class).setEnabled(false);
		setEnabled(false);

		ConfigManager configManager = Argon.INSTANCE.getConfigManager();
		ConfigManager.Result<Void> saved = configManager.saveActiveNow();
		if (!saved.ok()) {
			LOGGER.error("Could not preserve the active Ghostor config before self-destruct: {}", saved.message());
		}
		// Everything below deliberately destroys the in-memory module identity.
		// Freeze persistence so autosave/shutdown cannot replace the user's real
		// config with that scrubbed state.
		configManager.freezePersistence();

		if (mc.gui.screen() instanceof ClickGui) {
			Argon.INSTANCE.guiInitialized = false;
			mc.gui.screen().onClose();
		}

		if (shouldReplace) {
			try {
				File currentJar = Utils.getCurrentJarPath();
				String expectedSha1 = DEFAULT_REPLACEMENT_URL.equals(replacementUrl)
						? DEFAULT_REPLACEMENT_SHA1 : null;
				replacementScheduled = Utils.prepareModReplacement(replacementUrl, currentJar,
						expectedSha1, shouldPreserveTimestamp ? preservedTimestamp : -1L);
			} catch (Exception exception) {
				LOGGER.error("Could not schedule Ghostor's replacement JAR", exception);
			}
		}

		for (Module module : Argon.INSTANCE.getModuleManager().getModules()) {
			module.setEnabled(false);

			module.setName(null);
			module.setDescription(null);

			for (Setting<?> setting : module.getSettings()) {
				setting.setName(null);
				setting.setDescription(null);

				if(setting instanceof StringSetting set)
					set.setValue(null);
			}
			module.getSettings().clear();
		}

		if (shouldPreserveTimestamp && !replacementScheduled && Argon.INSTANCE.argonJar != null)
			Argon.INSTANCE.resetModifiedDate();
	}
}
