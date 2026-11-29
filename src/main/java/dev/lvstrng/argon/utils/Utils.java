package dev.lvstrng.argon.utils;

import com.mojang.logging.LogUtils;
import dev.lvstrng.argon.module.modules.client.ClickGUI;
import dev.lvstrng.argon.module.modules.client.SelfDestruct;
import java.awt.*;
import java.io.*;
import java.net.HttpURLConnection;
import java.net.URI;
import java.net.URISyntaxException;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.attribute.FileTime;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.jar.JarEntry;
import java.util.jar.JarFile;
import net.minecraft.client.multiplayer.PlayerInfo;
import net.minecraft.world.entity.Entity;
import org.slf4j.Logger;

import static dev.lvstrng.argon.Argon.mc;

public final class Utils {
	private static final Logger LOGGER = LogUtils.getLogger();
	private static final int CONNECT_TIMEOUT_MILLIS = 10_000;
	private static final int READ_TIMEOUT_MILLIS = 30_000;
	private static final long MAX_REPLACEMENT_SIZE = 128L * 1024L * 1024L;
	private static final int MAX_METADATA_SIZE = 1024 * 1024;
	private static final AtomicBoolean REPLACEMENT_PREPARING = new AtomicBoolean();

	public static Color getMainColor(int alpha, int increment) {
		int red = ClickGUI.red.getValueInt();
		int green = ClickGUI.green.getValueInt();
		int blue = ClickGUI.blue.getValueInt();

		if (ClickGUI.rainbow.getValue()) {
			return ColorUtils.getBreathingRGBColor(increment, alpha);
		} else {
			if (ClickGUI.breathing.getValue()) {
				return ColorUtils.getMainColor(new Color(red, green, blue, alpha), increment, 20);
			} else {
				return new Color(red, green, blue, alpha);
			}
		}
	}

	public static int getPing(Entity player) {
		if (mc.getConnection().getConnection() == null) return 0;

		PlayerInfo playerListEntry = mc.getConnection().getPlayerInfo((player.getUUID()));
		if (playerListEntry == null) return 0;
		return playerListEntry.getLatency();
	}

	public static File getCurrentJarPath() throws URISyntaxException {
		return new File(SelfDestruct.class.getProtectionDomain().getCodeSource().getLocation().toURI());
	}

	public static boolean prepareModReplacement(String downloadUrl, File currentJar,
			String expectedSha1, long preservedTimestamp) {
		if (downloadUrl == null || downloadUrl.isBlank()) {
			LOGGER.error("Ghostor replacement was not scheduled because the replacement URL is empty");
			return false;
		}
		if (currentJar == null || !currentJar.isFile() || !currentJar.getName().endsWith(".jar")) {
			LOGGER.error("Ghostor replacement was not scheduled because the active code source is not a JAR: {}",
					currentJar);
			return false;
		}
		if (!REPLACEMENT_PREPARING.compareAndSet(false, true)) {
			LOGGER.warn("A Ghostor replacement is already being prepared");
			return false;
		}

		Thread.ofPlatform().daemon(true).name("Ghostor replacement download").start(() -> {
			Path temporaryFile = null;
			try {
				Path target = currentJar.toPath().toAbsolutePath().normalize();
				Path parent = target.getParent();
				if (parent == null) throw new IOException("The active JAR has no parent directory");
				temporaryFile = Files.createTempFile(parent, ".ghostor-replacement-", ".jar.tmp");
				downloadReplacement(downloadUrl, temporaryFile, expectedSha1);
				validateReplacementJar(temporaryFile);
				Path preparedFile = temporaryFile;
				Runtime.getRuntime().addShutdownHook(Thread.ofPlatform()
						.name("Ghostor replacement install")
						.unstarted(() -> installPreparedReplacement(preparedFile, target, preservedTimestamp)));
				LOGGER.info("Ghostor replacement JAR is validated and will be installed during shutdown");
			} catch (Exception exception) {
				deleteQuietly(temporaryFile);
				REPLACEMENT_PREPARING.set(false);
				LOGGER.error("Ghostor replacement preparation failed; the active JAR was left unchanged", exception);
			}
		});
		return true;
	}

	private static void downloadReplacement(String downloadUrl, Path destination, String expectedSha1)
			throws IOException {
		URI uri;
		try {
			uri = URI.create(downloadUrl);
		} catch (IllegalArgumentException exception) {
			throw new IOException("Invalid replacement URL", exception);
		}
		if (!"https".equalsIgnoreCase(uri.getScheme()) && !"http".equalsIgnoreCase(uri.getScheme()))
			throw new IOException("Replacement URL must use HTTP or HTTPS");

		HttpURLConnection connection = (HttpURLConnection) uri.toURL().openConnection();
		connection.setRequestMethod("GET");
		connection.setConnectTimeout(CONNECT_TIMEOUT_MILLIS);
		connection.setReadTimeout(READ_TIMEOUT_MILLIS);
		connection.setInstanceFollowRedirects(true);
		connection.setRequestProperty("User-Agent", "Ghostor-SelfDestruct/1.0");
		try {
			int responseCode = connection.getResponseCode();
			if (responseCode < 200 || responseCode >= 300)
				throw new IOException("Replacement download returned HTTP " + responseCode);
			long declaredLength = connection.getContentLengthLong();
			if (declaredLength > MAX_REPLACEMENT_SIZE)
				throw new IOException("Replacement download exceeds the size limit");

			MessageDigest digest = sha1Digest();
			long total = 0L;
			try (InputStream input = new BufferedInputStream(connection.getInputStream());
				 OutputStream output = new BufferedOutputStream(Files.newOutputStream(destination))) {
				byte[] buffer = new byte[8192];
				int count;
				while ((count = input.read(buffer)) >= 0) {
					if (count == 0) continue;
					total += count;
					if (total > MAX_REPLACEMENT_SIZE)
						throw new IOException("Replacement download exceeds the size limit");
					digest.update(buffer, 0, count);
					output.write(buffer, 0, count);
				}
			}
			if (total == 0L) throw new IOException("Replacement download was empty");
			if (expectedSha1 != null) {
				String actualSha1 = HexFormat.of().formatHex(digest.digest());
				if (!actualSha1.equalsIgnoreCase(expectedSha1))
					throw new IOException("Replacement checksum did not match the trusted artifact");
			}
		} finally {
			connection.disconnect();
		}
	}

	private static MessageDigest sha1Digest() throws IOException {
		try {
			return MessageDigest.getInstance("SHA-1");
		} catch (NoSuchAlgorithmException exception) {
			throw new IOException("SHA-1 is unavailable", exception);
		}
	}

	private static void validateReplacementJar(Path path) throws IOException {
		try (JarFile jar = new JarFile(path.toFile())) {
			JarEntry metadataEntry = jar.getJarEntry("fabric.mod.json");
			if (metadataEntry == null) throw new IOException("Replacement is not a Fabric mod JAR");
			try (InputStream input = jar.getInputStream(metadataEntry)) {
				byte[] metadataBytes = input.readNBytes(MAX_METADATA_SIZE + 1);
				if (metadataBytes.length > MAX_METADATA_SIZE)
					throw new IOException("Replacement Fabric metadata is unexpectedly large");
				String metadata = new String(metadataBytes, java.nio.charset.StandardCharsets.UTF_8);
				if (!metadata.contains("\"id\"") || !metadata.contains("\"minecraft\"")
						|| !metadata.contains("26.2")) {
					throw new IOException("Replacement Fabric metadata is not compatible with Minecraft 26.2");
				}
			}
		}
	}

	private static void installPreparedReplacement(Path preparedFile, Path target, long preservedTimestamp) {
		Path backup = null;
		try {
			if (!Files.isRegularFile(preparedFile))
				throw new IOException("Prepared replacement is missing");
			Path parent = target.getParent();
			if (parent == null) throw new IOException("The active JAR has no parent directory");
			backup = Files.createTempFile(parent, ".ghostor-backup-", ".jar");
			Files.copy(target, backup, StandardCopyOption.REPLACE_EXISTING,
					StandardCopyOption.COPY_ATTRIBUTES);
			try {
				Files.move(preparedFile, target, StandardCopyOption.ATOMIC_MOVE,
						StandardCopyOption.REPLACE_EXISTING);
			} catch (AtomicMoveNotSupportedException exception) {
				Files.move(preparedFile, target, StandardCopyOption.REPLACE_EXISTING);
			}
			if (preservedTimestamp >= 0L)
				Files.setLastModifiedTime(target, FileTime.fromMillis(preservedTimestamp));
			deleteQuietly(backup);
			LOGGER.info("Ghostor replacement JAR installed successfully");
		} catch (Exception exception) {
			if (backup != null && Files.isRegularFile(backup)) {
				try {
					Files.copy(backup, target, StandardCopyOption.REPLACE_EXISTING,
							StandardCopyOption.COPY_ATTRIBUTES);
				} catch (IOException rollbackException) {
					exception.addSuppressed(rollbackException);
				}
			}
			LOGGER.error("Ghostor replacement installation failed; rollback was attempted", exception);
			deleteQuietly(preparedFile);
			deleteQuietly(backup);
		}
	}

	private static void deleteQuietly(Path path) {
		if (path == null) return;
		try {
			Files.deleteIfExists(path);
		} catch (IOException exception) {
			LOGGER.warn("Could not delete temporary replacement file {}", path, exception);
		}
	}
}
