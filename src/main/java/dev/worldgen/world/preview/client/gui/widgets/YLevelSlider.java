// Modified for Minecraft 26.3 Fabric in the OvOSSK fork with AI assistance. See NOTICE.
package dev.worldgen.world.preview.client.gui.widgets;

import dev.worldgen.world.preview.RenderSettings;
import dev.worldgen.world.preview.backend.WorkManager;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.AbstractSliderButton;
import net.minecraft.network.chat.Component;
import net.minecraft.util.Mth;

import java.util.function.BooleanSupplier;

public final class YLevelSlider extends AbstractSliderButton {
    private final RenderSettings settings;
    private final WorkManager workManager;
    private final BooleanSupplier ready;
    private int displayedY = Integer.MIN_VALUE;

    public YLevelSlider(RenderSettings settings, WorkManager workManager, BooleanSupplier ready) {
        super(0, 0, 100, 18, Component.empty(), 0);
        this.settings = settings;
        this.workManager = workManager;
        this.ready = ready;
        updateMessage();
    }

    @Override
    protected void updateMessage() {
        int y = settings.center().getY();
        if (y != displayedY) {
            displayedY = y;
            setMessage(Component.translatable("world_preview.preview.y_level", y));
        }
    }

    @Override
    protected void applyValue() {
        if (ready.getAsBoolean() && workManager.isSetup()) {
            settings.setY((int) Math.round(Mth.lerp(value, workManager.yMin(), workManager.highestSampleY())));
        }
    }

    @Override
    public void extractWidgetRenderState(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float partialTick) {
        active = ready.getAsBoolean() && workManager.isSetup();
        if (active) {
            int min = workManager.yMin();
            int max = workManager.highestSampleY();
            value = max > min ? Mth.clamp((settings.center().getY() - min) / (double) (max - min), 0, 1) : 0;
        }
        updateMessage();
        super.extractWidgetRenderState(graphics, mouseX, mouseY, partialTick);
    }
}
