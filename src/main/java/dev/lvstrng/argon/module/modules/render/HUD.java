package dev.lvstrng.argon.module.modules.render;

import dev.lvstrng.argon.Argon;
import dev.lvstrng.argon.event.events.HudListener;
import dev.lvstrng.argon.gui.ClickGui;
import dev.lvstrng.argon.gui.GhostorTheme;
import dev.lvstrng.argon.module.Category;
import dev.lvstrng.argon.module.Module;
import dev.lvstrng.argon.module.modules.client.ClickGUI;
import dev.lvstrng.argon.module.setting.BooleanSetting;
import dev.lvstrng.argon.utils.EncryptedString;
import dev.lvstrng.argon.utils.RenderUtils;
import dev.lvstrng.argon.utils.TextRenderer;
import dev.lvstrng.argon.utils.Utils;
import java.awt.*;
import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.multiplayer.PlayerInfo;

public final class HUD extends Module implements HudListener {
	private static final CharSequence argon = EncryptedString.of("Ghostor Client |");
	// Original Ghostor Module HUD visual constants (d93b016 / 9a2134a).
	private static final Color INFO_BACKGROUND = new Color(17, 22, 31, 248);
	private static final Color INFO_BORDER = new Color(76, 89, 112, 105);
	private static final Color MODULE_BACKGROUND = new Color(0, 0, 0, 175);
	private static final int MODULE_START_Y = 55;
	private static final int MODULE_TEXT_X_CUSTOM = 5;
	private static final int MODULE_TEXT_X_VANILLA = 8;
	private static final int MODULE_ROW_GAP = 0;
	private final BooleanSetting info = new BooleanSetting(EncryptedString.of("Info"), true);
	private final BooleanSetting modules = new BooleanSetting("Modules", true)
			.setDescription(EncryptedString.of("Renders module array list"));
	private final Map<Module, String> cachedNames = new IdentityHashMap<>();
	private List<Module> cachedEnabledModules = List.of();
	private boolean cachedCustomFont;

	public HUD() {
		super(EncryptedString.of("HUD"),
				EncryptedString.of("Renders the client version and enabled modules on the HUD"),
				-1,
				Category.RENDER);
		addSettings(info, modules);
	}

	@Override
	public void onEnable() {
		eventManager.add(HudListener.class, this);
		super.onEnable();
	}

	@Override
	public void onDisable() {
		eventManager.remove(HudListener.class, this);
		cachedNames.clear();
		cachedEnabledModules = List.of();
		super.onDisable();
	}

	@Override
	public void onRenderHud(HudEvent event) {
		if (mc.gui.screen() != Argon.INSTANCE.clickGui) {
			GuiGraphicsExtractor context = event.context;
			boolean customFont = ClickGUI.customFont.getValue();
			List<Module> enabledModules = enabledModules(customFont);

			if (!(mc.gui.screen() instanceof ClickGui)) {

				if (info.getValue() && mc.player != null) {
					RenderUtils.unscaledProjection(context);
					int argonOffset = 10;
					int argonOffset2 = 10 + TextRenderer.getWidth(argon);

					String ping = "Ping: "; // shrimple null check
					String fps = "FPS: " + mc.getFps() + " |";
					String server = mc.getCurrentServer() == null ? "None" : mc.getCurrentServer().ip;
					if (mc != null && mc.player != null && mc.getConnection() != null) {
						PlayerInfo entry = mc.getConnection().getPlayerInfo(mc.player.getUUID());
						if (entry != null) {
							ping += entry.getLatency() + " |";
						} else {
							ping += "N/A |";
						}
					} else {
						ping += "N/A |";
					}

				GhostorTheme.panel(context, 5, 6, argonOffset2 + TextRenderer.getWidth(fps) + TextRenderer.getWidth(ping) + TextRenderer.getWidth(server) + 35, 30, INFO_BACKGROUND, 6);
				GhostorTheme.outline(context, 5, 6, argonOffset2 + TextRenderer.getWidth(fps) + TextRenderer.getWidth(ping) + TextRenderer.getWidth(server) + 35, 30, INFO_BORDER, 6);

					TextRenderer.drawString(argon, context, argonOffset, 12, Utils.getMainColor(255, 4).getRGB());
					argonOffset += TextRenderer.getWidth(argon);

					TextRenderer.drawString(fps, context, argonOffset + 10, 12, Utils.getMainColor(255, 3).getRGB());
					TextRenderer.drawString(ping, context, (argonOffset + 10) + TextRenderer.getWidth(fps) + 10, 12, Utils.getMainColor(255, 2).getRGB());
					TextRenderer.drawString(server, context, (argonOffset + 10) + TextRenderer.getWidth(fps) + TextRenderer.getWidth(ping) + 20, 12, Utils.getMainColor(255, 1).getRGB());

					RenderUtils.scaledProjection(context);
				}
				if (modules.getValue()) {
					int offset = MODULE_START_Y;
					for (int index = 0; index < enabledModules.size(); index++) {
						Module module = enabledModules.get(index);
						RenderUtils.unscaledProjection(context);
						int charOffset = 6 + TextRenderer.getWidth(module.getName());

			RenderUtils.renderRoundedQuad(context, MODULE_BACKGROUND, 0, offset - 4, (charOffset + 5), offset + (mc.font.lineHeight * 2) - 1, 0, 0, 0, 5, 10);
						context.fillGradient(0, offset - 4, 2, offset + (mc.font.lineHeight * 2), Utils.getMainColor(255, index).getRGB(), Utils.getMainColor(255, index + 1).getRGB());

						int charOffset2 = customFont ? MODULE_TEXT_X_CUSTOM : MODULE_TEXT_X_VANILLA;

						TextRenderer.drawString(module.getName(), context, charOffset2, offset + (customFont ? 1 : 0), Utils.getMainColor(255, index).getRGB());

						offset += (mc.font.lineHeight * 2) + MODULE_ROW_GAP;
						RenderUtils.scaledProjection(context);
					}
				}
			}
		}
	}

	private List<Module> enabledModules(boolean customFont) {
		List<Module> allModules = Argon.INSTANCE.getModuleManager().getModules();
		int enabledCount = 0;
		boolean dirty = customFont != cachedCustomFont;
		for (Module module : allModules) {
			if (!module.isEnabled()) continue;
			enabledCount++;
			String cachedName = cachedNames.get(module);
			if (cachedName == null || !cachedName.contentEquals(module.getName())) dirty = true;
		}
		if (enabledCount != cachedEnabledModules.size()) dirty = true;
		if (!dirty) return cachedEnabledModules;

		ArrayList<Module> rebuilt = new ArrayList<>(enabledCount);
		cachedNames.clear();
		for (Module module : allModules) {
			if (!module.isEnabled()) continue;
			rebuilt.add(module);
			cachedNames.put(module, module.getName().toString());
		}
		rebuilt.sort((first, second) -> Integer.compare(
				TextRenderer.getWidth(second.getName()), TextRenderer.getWidth(first.getName())));
		cachedEnabledModules = List.copyOf(rebuilt);
		cachedCustomFont = customFont;
		return cachedEnabledModules;
	}
}
