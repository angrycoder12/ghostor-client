package dev.lvstrng.argon.module.modules.client;

import dev.lvstrng.argon.Argon;
import dev.lvstrng.argon.event.events.PacketReceiveListener;
import dev.lvstrng.argon.gui.ClickGui;
import dev.lvstrng.argon.module.Category;
import dev.lvstrng.argon.module.Module;
import dev.lvstrng.argon.module.setting.BooleanSetting;
import dev.lvstrng.argon.module.setting.MinMaxSetting;
import dev.lvstrng.argon.module.setting.ModeSetting;
import dev.lvstrng.argon.module.setting.NumberSetting;
import dev.lvstrng.argon.utils.EncryptedString;
import dev.lvstrng.argon.utils.ClientState;
import net.minecraft.network.protocol.game.ClientboundOpenScreenPacket;
import org.lwjgl.glfw.GLFW;

public final class ClickGUI extends Module implements PacketReceiveListener {
	public static final NumberSetting red = new NumberSetting(EncryptedString.of("Red"), 0, 255, 255, 1);
	public static final NumberSetting green = new NumberSetting(EncryptedString.of("Green"), 0, 255, 0, 1);
	public static final NumberSetting blue = new NumberSetting(EncryptedString.of("Blue"), 0, 255, 50, 1);

	public static final NumberSetting alphaWindow = new NumberSetting(EncryptedString.of("Window Alpha"), 0, 255, 170, 1);

	public static final BooleanSetting breathing = new BooleanSetting(EncryptedString.of("Breathing"), true)
			.setDescription(EncryptedString.of("Color breathing effect (only with rainbow off)"));
	public static final BooleanSetting rainbow = new BooleanSetting(EncryptedString.of("Rainbow"), true)
			.setDescription(EncryptedString.of("Enables LGBTQ mode"));

	public static final BooleanSetting background = new BooleanSetting(EncryptedString.of("Background"), false).setDescription(EncryptedString.of("Renders the background of the Click Gui"));
	public static final BooleanSetting customFont = new BooleanSetting(EncryptedString.of("Custom Font"), true);

	private final BooleanSetting preventClose = new BooleanSetting(EncryptedString.of("Prevent Close"), true)
			.setDescription(EncryptedString.of("For servers with freeze plugins that don't let you open the GUI"));

	public static final NumberSetting roundQuads = new NumberSetting(EncryptedString.of("Roundness"), 1, 10, 5, 1);
	public static final ModeSetting<AnimationMode> animationMode = new ModeSetting<>(EncryptedString.of("Animations"), AnimationMode.Normal, AnimationMode.class);
	public static final BooleanSetting antiAliasing = new BooleanSetting(EncryptedString.of("MSAA"), true)
			.setDescription(EncryptedString.of("Anti Aliasing | This can impact performance if you're using tracers but gives them a smoother look |"));

	public enum AnimationMode {
		Normal, Positive, Off;
	}
	private boolean packetListenerRegistered;
	private boolean screenRemovalInProgress;
	private boolean customFontSettingAdded;

	public ClickGUI() {
		super(EncryptedString.of("Ghostor"),
				EncryptedString.of("Settings for the client"),
				GLFW.GLFW_KEY_RIGHT_SHIFT,
				Category.CLIENT);

		addSettings(red, green, blue, alphaWindow, breathing, rainbow, background,
				preventClose, roundQuads, animationMode, antiAliasing);
	}

	/**
	 * Appends this newer setting after the legacy keybind has been registered.
	 * Legacy profiles address settings by list index, so inserting it in the
	 * constructor would shift every older ClickGUI setting and its keybind.
	 */
	public void addCustomFontSetting() {
		if (customFontSettingAdded) return;
		addSetting(customFont);
		customFontSettingAdded = true;
	}

	@Override
	public void onEnable() {
		if (!ClientState.canOpenClickGui()) {
			setEnabledStatus(false);
			return;
		}
		if (!packetListenerRegistered) {
			eventManager.add(PacketReceiveListener.class, this);
			packetListenerRegistered = true;
		}
		Argon.INSTANCE.previousScreen = mc.gui.screen();
		Argon.INSTANCE.guiInitialized = true;

		if (Argon.INSTANCE.clickGui != null) {
			mc.gui.setScreen(Argon.INSTANCE.clickGui);
		}

		super.onEnable();
	}

	@Override
	public void onDisable() {
		if (packetListenerRegistered) {
			eventManager.remove(PacketReceiveListener.class, this);
			packetListenerRegistered = false;
		}
		Argon.INSTANCE.guiInitialized = false;

		if (!screenRemovalInProgress && mc.gui.screen() instanceof ClickGui) {
			Argon.INSTANCE.clickGui.onGuiClose();
		}

		super.onDisable();
	}

	public void onScreenRemoved() {
		Argon.INSTANCE.guiInitialized = false;
		if (!isEnabled()) return;
		screenRemovalInProgress = true;
		try {
			setEnabled(false);
		} finally {
			screenRemovalInProgress = false;
		}
	}

	@Override
	protected boolean persistEnabledState() {
		return false;
	}


	@Override
	public void onPacketReceive(PacketReceiveEvent event) {
		if (Argon.INSTANCE.guiInitialized) {
			if (event.packet instanceof ClientboundOpenScreenPacket) {
				if (preventClose.getValue())
					event.cancel();
			}
		}
	}
}
