package com.custom.farmmacro;

import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.client.gui.widget.ButtonWidget;
import net.minecraft.client.gui.widget.TextFieldWidget;
import net.minecraft.client.network.ClientPlayerEntity;
import net.minecraft.text.Text;
import net.minecraft.util.math.MathHelper;

import java.util.List;
import java.util.Locale;

public class FarmMacroScreen extends Screen {

    private static final int ROW_HEIGHT = 22;
    private static final int COLOR_WHITE = 0xFFFFFFFF;
    private static final int COLOR_GRAY = 0xFFAAAAAA;
    private static final int COLOR_GREEN = 0xFF55FF55;
    private static final int COLOR_RED = 0xFFFF5555;
    private static final int COLOR_YELLOW = 0xFFFFFF55;

    private final MacroEngine engine = MacroEngine.get();

    // ---- state that must survive init() (resize / rebuild) ----
    private MacroStep.ActionType selectedType = MacroStep.ActionType.WAIT;
    private boolean unitMinutes = false;
    private String durationText = "1";
    private float capturedYaw = 0f;
    private float capturedPitch = 0f;
    private boolean closeAfterTransfer = true;
    private int page = 0;
    private String feedback = "";
    private int feedbackColor = COLOR_GRAY;

    // ---- widgets / layout (rebuilt in init()) ----
    private ButtonWidget startStopButton;
    private TextFieldWidget durationField;
    private int contentX;
    private int contentW;
    private int listTop;
    private int rowsPerPage;

    public FarmMacroScreen() {
        super(Text.literal("Farm Macro"));
        MinecraftClient mc = MinecraftClient.getInstance();
        if (mc.player != null) {
            capturedYaw = mc.player.getYaw();
            capturedPitch = mc.player.getPitch();
        }
    }

    /** Keep the world (and the macro's world-based behaviour) running while the GUI is open. */
    @Override
    public boolean shouldPause() {
        return false;
    }

    @Override
    public void removed() {
        MacroConfigManager.save(engine); // auto-save on close
    }

    // =====================================================================================
    // Layout
    // =====================================================================================

    @Override
    protected void init() {
        contentW = Math.min(this.width - 20, 340);
        contentX = (this.width - contentW) / 2;

        // ---- top control bar ----
        int third = (contentW - 8) / 3;
        int y = 24;
        startStopButton = this.addDrawableChild(ButtonWidget.builder(Text.literal(startStopLabel()), b -> toggleMacro())
                .dimensions(contentX, y, third, 20).build());
        this.addDrawableChild(ButtonWidget.builder(loopLabel(), b -> {
            engine.setLoopEnabled(!engine.isLoopEnabled());
            b.setMessage(loopLabel());
        }).dimensions(contentX + third + 4, y, third, 20).build());
        this.addDrawableChild(ButtonWidget.builder(Text.literal("Save Config"), b -> saveNow())
                .dimensions(contentX + 2 * (third + 4), y, third, 20).build());

        // ---- step builder: [<] [Type] [duration] [sec/min] ----
        y = 62;
        int arrowW = 20;
        int fieldW = 60;
        int unitW = 40;
        int typeW = contentW - arrowW - fieldW - unitW - 12;
        int x = contentX;
        this.addDrawableChild(ButtonWidget.builder(Text.literal("<"), b -> {
            selectedType = selectedType.previous();
            rebuild();
        }).dimensions(x, y, arrowW, 20).build());
        x += arrowW + 4;
        this.addDrawableChild(ButtonWidget.builder(Text.literal(selectedType.label() + " >"), b -> {
            selectedType = selectedType.next();
            rebuild();
        }).dimensions(x, y, typeW, 20).build());
        x += typeW + 4;

        durationField = new TextFieldWidget(this.textRenderer, x, y, fieldW, 20, Text.literal("Duration"));
        durationField.setMaxLength(12);
        durationField.setTextPredicate(s -> s.matches("[0-9]*[.,]?[0-9]*"));
        durationField.setText(durationText);
        durationField.setChangedListener(s -> durationText = s);
        this.addDrawableChild(durationField);
        x += fieldW + 4;

        this.addDrawableChild(ButtonWidget.builder(Text.literal(unitMinutes ? "min" : "sec"), b -> {
            unitMinutes = !unitMinutes;
            b.setMessage(Text.literal(unitMinutes ? "min" : "sec"));
        }).dimensions(x, y, unitW, 20).build());

        // ---- step builder row 2: [Capture Look] [Close After] [Add Step] ----
        y = 86;
        ButtonWidget capture = this.addDrawableChild(ButtonWidget.builder(Text.literal("Capture Look"), b -> captureLook())
                .dimensions(contentX, y, third, 20).build());
        capture.active = selectedType == MacroStep.ActionType.LOOK_AT;

        ButtonWidget closeBtn = this.addDrawableChild(ButtonWidget.builder(closeAfterLabel(), b -> {
            closeAfterTransfer = !closeAfterTransfer;
            b.setMessage(closeAfterLabel());
        }).dimensions(contentX + third + 4, y, third, 20).build());
        closeBtn.active = selectedType == MacroStep.ActionType.CHEST_QUICK_MOVE_ALL;

        this.addDrawableChild(ButtonWidget.builder(Text.literal("Add Step"), b -> addStep())
                .dimensions(contentX + 2 * (third + 4), y, third, 20).build());

        // ---- step list ----
        listTop = 142;
        int navY = this.height - 26;
        rowsPerPage = Math.max(1, (navY - 14 - listTop) / ROW_HEIGHT);

        List<MacroStep> steps = engine.getSteps();
        int total = steps.size();
        int pages = Math.max(1, (total + rowsPerPage - 1) / rowsPerPage);
        page = MathHelper.clamp(page, 0, pages - 1);
        int first = page * rowsPerPage;

        int btnW = 30;
        int btnX = contentX + contentW - (btnW * 3 + 4);
        for (int r = 0; r < rowsPerPage && first + r < total; r++) {
            final int idx = first + r;
            int ry = listTop + r * ROW_HEIGHT;

            ButtonWidget up = this.addDrawableChild(ButtonWidget.builder(Text.literal("Up"), b -> {
                engine.moveStep(idx, -1);
                rebuild();
            }).dimensions(btnX, ry, btnW, 20).build());
            up.active = idx > 0;

            ButtonWidget down = this.addDrawableChild(ButtonWidget.builder(Text.literal("Dn"), b -> {
                engine.moveStep(idx, 1);
                rebuild();
            }).dimensions(btnX + btnW + 2, ry, btnW, 20).build());
            down.active = idx < total - 1;

            this.addDrawableChild(ButtonWidget.builder(Text.literal("Del"), b -> {
                engine.removeStep(idx);
                rebuild();
            }).dimensions(btnX + (btnW + 2) * 2, ry, btnW, 20).build());
        }

        // ---- bottom navigation ----
        this.addDrawableChild(ButtonWidget.builder(Text.literal("< Prev"), b -> {
            page = Math.max(0, page - 1);
            rebuild();
        }).dimensions(contentX, navY, 60, 20).build()).active = page > 0;

        this.addDrawableChild(ButtonWidget.builder(Text.literal("Done"), b -> this.client.setScreen(null))
                .dimensions(contentX + (contentW - 80) / 2, navY, 80, 20).build());

        final int lastPage = pages - 1;
        this.addDrawableChild(ButtonWidget.builder(Text.literal("Next >"), b -> {
            page = Math.min(lastPage, page + 1);
            rebuild();
        }).dimensions(contentX + contentW - 60, navY, 60, 20).build()).active = page < lastPage;
    }

    private void rebuild() {
        this.clearAndInit();
    }

    // =====================================================================================
    // Actions
    // =====================================================================================

    private void toggleMacro() {
        MinecraftClient mc = this.client;
        if (engine.isRunning()) {
            engine.stop(mc);
            return;
        }
        if (engine.start(mc)) {
            mc.setScreen(null); // close the GUI so the macro runs with a normal in-game view
        } else {
            setFeedback("Cannot start: add at least one step and be in a world.", COLOR_RED);
        }
    }

    private void saveNow() {
        if (MacroConfigManager.save(engine)) {
            setFeedback("Saved to " + MacroConfigManager.getPath().getFileName(), COLOR_GREEN);
        } else {
            setFeedback("Save failed - see latest.log", COLOR_RED);
        }
    }

    private void captureLook() {
        ClientPlayerEntity player = this.client.player;
        if (player == null) {
            setFeedback("No player to read the look direction from.", COLOR_RED);
            return;
        }
        capturedYaw = player.getYaw();
        capturedPitch = MathHelper.clamp(player.getPitch(), -90f, 90f);
        setFeedback(String.format(Locale.ROOT, "Captured yaw %.1f, pitch %.1f", capturedYaw, capturedPitch), COLOR_GREEN);
    }

    private void addStep() {
        double value;
        try {
            value = Double.parseDouble(durationText.trim().replace(',', '.'));
        } catch (NumberFormatException e) {
            setFeedback("Duration must be a number, e.g. 0.5 or 45.", COLOR_RED);
            return;
        }
        if (Double.isNaN(value) || Double.isInfinite(value) || value < 0) {
            setFeedback("Duration must be zero or positive.", COLOR_RED);
            return;
        }
        double ms = value * (unitMinutes ? 60_000.0 : 1000.0);
        if (ms > MacroStep.MAX_DURATION_MS) {
            setFeedback("Duration too long (max 7 days).", COLOR_RED);
            return;
        }

        MacroStep step = new MacroStep(selectedType, Math.round(ms));
        if (selectedType == MacroStep.ActionType.LOOK_AT) {
            step.targetYaw = capturedYaw;
            step.targetPitch = MathHelper.clamp(capturedPitch, -90f, 90f);
        }
        if (selectedType == MacroStep.ActionType.CHEST_QUICK_MOVE_ALL) {
            step.closeAfterTransfer = closeAfterTransfer;
        }
        engine.addStep(step);
        page = Integer.MAX_VALUE; // jump to the last page; init() clamps it
        setFeedback("Added: " + step.describe(), COLOR_GREEN);
        rebuild();
    }

    private void setFeedback(String text, int color) {
        feedback = text;
        feedbackColor = color;
    }

    // =====================================================================================
    // Labels
    // =====================================================================================

    private String startStopLabel() {
        return engine.isRunning() ? "Stop" : "Start";
    }

    private Text loopLabel() {
        return Text.literal("Loop: " + (engine.isLoopEnabled() ? "ON" : "OFF"));
    }

    private Text closeAfterLabel() {
        return Text.literal("Close After: " + (closeAfterTransfer ? "ON" : "OFF"));
    }

    // =====================================================================================
    // Rendering
    // =====================================================================================

    @Override
    public void render(DrawContext context, int mouseX, int mouseY, float delta) {
        startStopButton.setMessage(Text.literal(startStopLabel()));

        // super.render draws the (blurred) background and all widgets; do not call renderBackground separately.
        super.render(context, mouseX, mouseY, delta);

        // ---- status line ----
        List<MacroStep> steps = engine.getSteps();
        String status;
        int statusColor;
        if (engine.isRunning() && engine.getCurrentStep() != null) {
            MacroStep cur = engine.getCurrentStep();
            status = String.format(Locale.ROOT, "RUNNING  |  Step %d/%d: %s  |  %s",
                    engine.getCurrentStepIndex() + 1, steps.size(), cur.type.name(),
                    MacroStep.formatCountdown(engine.getRemainingMs()));
            statusColor = COLOR_GREEN;
        } else {
            status = "STOPPED";
            statusColor = COLOR_RED;
        }
        context.drawTextWithShadow(this.textRenderer, "Farm Macro  -  " + status, contentX, 10, statusColor);

        // ---- builder labels / hints ----
        context.drawTextWithShadow(this.textRenderer, "New step  (type / duration / unit)", contentX, 51, COLOR_GRAY);

        String hint = null;
        if (selectedType == MacroStep.ActionType.LOOK_AT) {
            hint = String.format(Locale.ROOT, "Look target: yaw %.1f, pitch %.1f  (Capture Look to update)", capturedYaw, capturedPitch);
        } else if (selectedType == MacroStep.ActionType.CHEST_QUICK_MOVE_ALL) {
            hint = "Duration = max time to wait for a container to open. 1 slot / 3 ticks.";
        } else if (selectedType == MacroStep.ActionType.RIGHT_CLICK_WORLD || selectedType == MacroStep.ActionType.LEFT_CLICK_WORLD
                || selectedType == MacroStep.ActionType.CLOSE_SCREEN) {
            hint = "Acts once, then waits out the remaining duration.";
        }
        if (hint != null) {
            context.drawTextWithShadow(this.textRenderer, this.textRenderer.trimToWidth(hint, contentW), contentX, 112, COLOR_GRAY);
        }
        if (!feedback.isEmpty()) {
            context.drawTextWithShadow(this.textRenderer, this.textRenderer.trimToWidth(feedback, contentW), contentX, 124, feedbackColor);
        }

        // ---- step list ----
        context.drawTextWithShadow(this.textRenderer, "Steps (" + steps.size() + ")", contentX, 132, COLOR_WHITE);

        int first = page * rowsPerPage;
        int activeIdx = engine.isRunning() ? engine.getCurrentStepIndex() : -1;
        int labelW = contentW - 100;
        for (int r = 0; r < rowsPerPage && first + r < steps.size(); r++) {
            int idx = first + r;
            String label = "#" + (idx + 1) + " " + steps.get(idx).describe();
            int color = idx == activeIdx ? COLOR_YELLOW : COLOR_WHITE;
            context.drawTextWithShadow(this.textRenderer, this.textRenderer.trimToWidth(label, labelW),
                    contentX + 2, listTop + r * ROW_HEIGHT + 6, color);
        }

        int pages = Math.max(1, (steps.size() + rowsPerPage - 1) / rowsPerPage);
        String pageText = "Page " + (page + 1) + "/" + pages;
        int pw = this.textRenderer.getWidth(pageText);
        context.drawTextWithShadow(this.textRenderer, pageText, (this.width - pw) / 2, this.height - 40, COLOR_GRAY);
    }
}
