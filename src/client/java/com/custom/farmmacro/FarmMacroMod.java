package com.custom.farmmacro;

import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.keybinding.v1.KeyBindingHelper;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.fabricmc.fabric.api.client.rendering.v1.hud.HudElementRegistry;
import net.fabricmc.fabric.api.client.rendering.v1.hud.VanillaHudElements;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.option.KeyBinding;
import net.minecraft.client.util.InputUtil;
import net.minecraft.util.Identifier;
import org.lwjgl.glfw.GLFW;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.Locale;

/**
 * Client-only entrypoint. Nothing here touches the network protocol, so it is safe on any server.
 *
 * Keybind safety: the macro never reads or fakes raw key codes for gameplay. The two keybinds below are
 * ordinary, rebindable KeyBindings (GLFW codes are only their DEFAULTS), and every in-game action the macro
 * performs goes through the player's own movement / attack / use KeyBindings, PlayerInventory slot
 * selection or screen-handler clicks, so any custom layout (mouse buttons, non-number hotbar keys) works.
 */
public class FarmMacroMod implements ClientModInitializer {

    public static final String MOD_ID = "farmmacro";
    public static final Logger LOGGER = LoggerFactory.getLogger(MOD_ID);

    private static final int HUD_COLOR = 0xFF55FF55; // ARGB: alpha must be set or the text is invisible

    private static KeyBinding openGuiKey;
    private static KeyBinding toggleMacroKey;

    @Override
    public void onInitializeClient() {
        MacroEngine engine = MacroEngine.get();
        MacroConfigManager.load(engine); // active config + named presets from config/farmmacro/

        // --- keybinds (category shown as "Farm Macro" via the lang file) ---
        KeyBinding.Category category = KeyBinding.Category.create(Identifier.of(MOD_ID, "main"));
        openGuiKey = KeyBindingHelper.registerKeyBinding(new KeyBinding(
                "key.farmmacro.open_gui", InputUtil.Type.KEYSYM, GLFW.GLFW_KEY_M, category));
        toggleMacroKey = KeyBindingHelper.registerKeyBinding(new KeyBinding(
                "key.farmmacro.toggle", InputUtil.Type.KEYSYM, GLFW.GLFW_KEY_K, category));

        // --- main loop ---
        ClientTickEvents.END_CLIENT_TICK.register(client -> {
            while (openGuiKey.wasPressed()) {
                if (client.player != null && client.currentScreen == null) {
                    client.setScreen(new FarmMacroScreen());
                }
            }
            while (toggleMacroKey.wasPressed()) {
                if (client.player != null && client.currentScreen == null) {
                    engine.toggle(client);
                }
            }
            engine.onTick(client);
        });

        // --- fail-safe: never keep keys held across a disconnect ---
        ClientPlayConnectionEvents.DISCONNECT.register((handler, client) -> engine.stop(client, "Stopped (disconnected)"));

        // --- HUD status line (only while running and our GUI is closed) ---
        HudElementRegistry.attachElementAfter(
                VanillaHudElements.MISC_OVERLAYS,
                Identifier.of(MOD_ID, "status"),
                (context, tickCounter) -> {
                    MinecraftClient mc = MinecraftClient.getInstance();
                    MacroStep step = engine.getCurrentStep();
                    if (!engine.isRunning() || step == null
                            || mc.currentScreen instanceof FarmMacroScreen
                            || mc.options.hudHidden) {
                        return;
                    }
                    String text = String.format(Locale.ROOT, "[Macro ON] Step %d/%d: %s (%s remaining)",
                            engine.getCurrentStepIndex() + 1,
                            engine.getSteps().size(),
                            step.type.name(),
                            MacroStep.formatCountdownShort(engine.getRemainingMs()));
                    context.drawTextWithShadow(mc.textRenderer, text, 6, 6, HUD_COLOR);
                });

        LOGGER.info("Farm Macro loaded ({} steps, {} presets)", engine.getSteps().size(), engine.getPresetNames().size());
    }
}
