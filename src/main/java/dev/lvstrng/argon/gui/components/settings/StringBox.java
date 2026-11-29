package dev.lvstrng.argon.gui.components.settings;

import dev.lvstrng.argon.Argon;
import dev.lvstrng.argon.gui.components.ModuleButton;
import dev.lvstrng.argon.gui.GhostorTheme;
import dev.lvstrng.argon.module.modules.client.ClickGUI;
import dev.lvstrng.argon.module.setting.Setting;
import dev.lvstrng.argon.module.setting.StringSetting;
import dev.lvstrng.argon.utils.*;
import org.lwjgl.glfw.GLFW;

import java.awt.*;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.CharacterEvent;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.network.chat.Component;

public final class StringBox extends RenderableSetting {
	private static final int MAX_VALUE_LENGTH = 4096;
    private final StringSetting setting;
    private Color currentAlpha;

    public StringBox(ModuleButton parent, Setting<?> setting, int offset) {
        super(parent, setting, offset);
        this.setting = (StringSetting) setting;
    }

    @Override
    public void render(GuiGraphicsExtractor context, int mouseX, int mouseY, float delta) {
        super.render(context, mouseX, mouseY, delta);

		TextRenderer.drawString(setting.getName(), context, parentX() + 20 ,(parentY() + parentOffset() + offset) + 9, GhostorTheme.TEXT.getRGB());
		String value = setting.getValue().length() <= 16 ? setting.getValue() : setting.getValue().substring(0, 16) + "…";
		int valueX = parentX() + parentWidth() - 20 - TextRenderer.getWidth(value);
		GhostorTheme.panel(context, valueX - 7, parentY() + parentOffset() + offset + 6, parentX() + parentWidth() - 13, parentY() + parentOffset() + offset + parentHeight() - 6, GhostorTheme.SURFACE_HOVER, 4);
		TextRenderer.drawString(value, context, valueX, (parentY() + parentOffset() + offset) + 9, GhostorTheme.TEXT_MUTED.getRGB());

        if (!parent.parent.dragging) {
            int toHoverAlpha = isHovered(mouseX, mouseY) ? 15 : 0;

            if (currentAlpha == null)
                currentAlpha = new Color(255, 255, 255, toHoverAlpha);
            else currentAlpha = new Color(255, 255, 255, currentAlpha.getAlpha());

            if (currentAlpha.getAlpha() != toHoverAlpha)
                currentAlpha = ColorUtils.smoothAlphaTransition(0.05F, toHoverAlpha, currentAlpha);

            context.fill(parentX(), parentY() + parentOffset() + offset, parentX() + parentWidth(), parentY() + parentOffset() + offset + parentHeight(), currentAlpha.getRGB());
        }
    }

    @Override
    public void mouseClicked(double mouseX, double mouseY, int button) {
        if(isHovered(mouseX, mouseY) && button == GLFW.GLFW_MOUSE_BUTTON_LEFT) {
            Argon.INSTANCE.clickGui.suspendForChildScreen();
            mc.gui.setScreen(new Screen(Component.empty()) {
                private String content = setting.getValue();
                private boolean returningToGhostor;

                @Override
                public void extractRenderState(GuiGraphicsExtractor context, int mouseX, int mouseY, float delta) {
                    RenderUtils.unscaledProjection(context);
                    mouseX *= (int) Minecraft.getInstance().getWindow().getGuiScale();
                    mouseY *= (int) Minecraft.getInstance().getWindow().getGuiScale();
                    super.extractRenderState(context, mouseX, mouseY, delta);

                    context.fill(0, 0, mc.getWindow().getWidth(), mc.getWindow().getHeight(), new Color(0, 0, 0, ClickGUI.background.getValue() ? 200 : 0).getRGB());

                    int screenMidX = mc.getWindow().getWidth() / 2;
                    int screenMidY = mc.getWindow().getHeight() / 2;

                    int contentWidth = Math.max(TextRenderer.getWidth(content), 600);
                    int width = contentWidth + 30;

                    int startX = screenMidX - (width / 2);
                    int startY = screenMidY - 30;

					GhostorTheme.panel(context, startX, startY, startX + width, screenMidY + 36, GhostorTheme.SURFACE, GhostorTheme.RADIUS);
					GhostorTheme.outline(context, startX, startY, startX + width, screenMidY + 36, GhostorTheme.BORDER, GhostorTheme.RADIUS);
					TextRenderer.drawCenteredString(setting.getName(), context, screenMidX, startY + 10, GhostorTheme.TEXT.getRGB());
					GhostorTheme.panel(context, startX + 10, screenMidY, startX + width - 10, screenMidY + 30, GhostorTheme.SURFACE_ELEVATED, 5);
					GhostorTheme.outline(context, startX + 10, screenMidY, startX + width - 10, screenMidY + 30, GhostorTheme.ACCENT, 5);

					TextRenderer.drawString(content, context, startX + 15, screenMidY + 8, GhostorTheme.TEXT.getRGB());

                    RenderUtils.scaledProjection(context);
                }

                @Override
                public boolean keyPressed(KeyEvent keyInput) {
                    int keyCode = keyInput.key();
                    int modifiers = keyInput.modifiers();

                    if(keyCode == GLFW.GLFW_KEY_ESCAPE) {
                        setting.setValue(content.strip());
                        returningToGhostor = true;
                        if (ClientState.hasActiveWorld()) {
                            Argon.INSTANCE.clickGui.resumeFromChildScreen();
                            mc.gui.setScreen(Argon.INSTANCE.clickGui);
                        } else {
							Argon.INSTANCE.clickGui.closeSuspendedChildScreen();
                            mc.gui.setScreen(null);
                        }
                        return true;
                    }

                    if(isPasteShortcut(keyInput)) {
						String clipboard = mc.keyboardHandler.getClipboard();
						int remaining = MAX_VALUE_LENGTH - content.length();
						if (remaining > 0 && !clipboard.isEmpty()) {
							content += clipboard.substring(0, Math.min(remaining, clipboard.length()));
						}
                        return true;
                    }

                    if(isCopyShortcut(keyInput)) {
                        mc.keyboardHandler.setClipboard(content);
                        return true;
                    }

                    if(keyCode == GLFW.GLFW_KEY_BACKSPACE) {
                        if(!content.isEmpty()) {
                            content = content.substring(0, content.length() - 1);
                        }
                        return true;
                    }

                    return super.keyPressed(keyInput);
                }

                @Override
                public void removed() {
                    super.removed();
                    if (returningToGhostor) return;

                    // If a disconnect, server screen, or another screen replaces the
                    // editor, it never receives Escape. Finish the suspended GUI
                    // lifecycle here so Prevent Close's packet listener cannot leak.
					Argon.INSTANCE.clickGui.closeSuspendedChildScreen();
                }

                @Override
                public void extractBackground(GuiGraphicsExtractor context, int mouseX, int mouseY, float delta) {
                }

                @Override
                public boolean charTyped(CharacterEvent charInput) {
                    if (!charInput.isAllowedChatCharacter()) {
                        return super.charTyped(charInput);
                    }

					String typed = charInput.codepointAsString();
					if (content.length() + typed.length() <= MAX_VALUE_LENGTH) content += typed;
                    return true;
                }

                @Override
                public boolean shouldCloseOnEsc() {
                    return false;
                }

                private boolean isCopyShortcut(KeyEvent keyInput) {
                    return keyInput.key() == GLFW.GLFW_KEY_C && (keyInput.modifiers() & GLFW.GLFW_MOD_CONTROL) != 0;
                }

                private boolean isPasteShortcut(KeyEvent keyInput) {
                    return keyInput.key() == GLFW.GLFW_KEY_V && (keyInput.modifiers() & GLFW.GLFW_MOD_CONTROL) != 0;
                }
            });
        }
        super.mouseClicked(mouseX, mouseY, button);
    }

}
