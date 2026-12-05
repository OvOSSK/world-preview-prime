// Modified for Minecraft 26.3 Fabric in the OvOSSK fork with AI assistance. See NOTICE.
package dev.worldgen.world.preview.client.gui.screens;

import dev.worldgen.world.preview.WorldPreview;
import dev.worldgen.world.preview.WorldPreviewConfig;
import dev.worldgen.world.preview.RenderSettings;
import dev.worldgen.world.preview.backend.color.PreviewData;
import dev.worldgen.world.preview.client.gui.screens.settings.BiomesTab;
import dev.worldgen.world.preview.client.gui.screens.settings.CacheTab;
import dev.worldgen.world.preview.client.gui.screens.settings.DimensionsTab;
import dev.worldgen.world.preview.client.gui.screens.settings.GeneralTab;
import dev.worldgen.world.preview.client.gui.screens.settings.HeightmapTab;
import dev.worldgen.world.preview.client.gui.screens.settings.SamplingTab;
import dev.worldgen.world.preview.reload.biomecolor.BiomeColorEntry;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.tabs.Tab;
import net.minecraft.client.gui.components.tabs.TabManager;
import net.minecraft.client.gui.components.tabs.MenuTabBar;
import net.minecraft.client.gui.layouts.FrameLayout;
import net.minecraft.client.gui.layouts.GridLayout;
import net.minecraft.client.gui.navigation.ScreenRectangle;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.network.chat.CommonComponents;
import net.minecraft.resources.Identifier;
import net.minecraft.util.Mth;

import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

import static dev.worldgen.world.preview.client.WorldPreviewComponents.SETTINGS_TITLE;

public class SettingsScreen extends Screen {
    public static final Identifier HEADER_SEPERATOR = Identifier.parse("textures/gui/header_separator.png");
    public static final Identifier FOOTER_SEPERATOR = Identifier.parse("textures/gui/footer_separator.png");
    public static final Identifier LIGHT_DIRT_BACKGROUND = Identifier.parse("textures/gui/light_dirt_background.png");

    private final Screen lastScreen;
    private final PreviewContainer previewContainer;
    private final SamplingSettings initialSampling = SamplingSettings.current();
    private final Map<Identifier, CustomBiome> initialOverrides;

    private TabManager tabManager;
    private MenuTabBar tabNavigationBar;
    private GridLayout bottomButtons;
    private List<Tab> tabs = List.of();

    public SettingsScreen(Screen lastScreen, PreviewContainer previewContainer) {
        super(SETTINGS_TITLE);
        this.lastScreen = lastScreen;
        this.previewContainer = previewContainer;
        this.initialOverrides = biomeOverrides();

        this.tabManager = new TabManager(this::addRenderableWidget, this::removeWidget);
    }

    @Override
    protected void init() {
        tabs = List.of(
                new GeneralTab(minecraft),
                new CacheTab(minecraft, previewContainer.dataProvider()),
                new SamplingTab(minecraft),
                new HeightmapTab(minecraft, previewContainer.previewData()),
                new DimensionsTab(minecraft, previewContainer.levelStemKeys()),
                new BiomesTab(minecraft, previewContainer)
        );
        tabNavigationBar = MenuTabBar.builder(tabManager, this.width)
                .addTabs(tabs.toArray(new Tab[0]))
                .build();
        tabNavigationBar.selectTab(0, false);
        addRenderableWidget(tabNavigationBar);

        bottomButtons = new GridLayout().columnSpacing(10);
        GridLayout.RowHelper rowHelper = bottomButtons.createRowHelper(1);
        rowHelper.addChild(Button.builder(CommonComponents.GUI_BACK, button -> onClose()).build());
        this.bottomButtons.visitWidgets((abstractWidget) -> {
            abstractWidget.setTabOrderGroup(1);
            this.addRenderableWidget(abstractWidget);
        });

        repositionElements();
    }

    @Override
    public void repositionElements() {
        if (tabNavigationBar != null) {
            tabNavigationBar.arrangeElements(this.width);

            bottomButtons.arrangeElements();
            FrameLayout.centerInRectangle(this.bottomButtons, 0, this.height - 36, this.width, 36);
            int i = this.tabNavigationBar.getRectangle().bottom();
            ScreenRectangle screenRectangle = new ScreenRectangle(0, i, this.width, this.bottomButtons.getY() - i);
            this.tabManager.setTabArea(screenRectangle);
        }
    }

    @Override
    public void extractRenderState(GuiGraphicsExtractor graphics, int i, int j, float f) {
        graphics.blit(RenderPipelines.GUI_TEXTURED, FOOTER_SEPERATOR, 0, Mth.roundToward(this.height - 36 - 2, 2), 0.0F, 0.0F, this.width, 2, 32, 2);
        super.extractRenderState(graphics, i, j, f);
    }

    @Override
    public void onClose() {
        Map<Identifier, CustomBiome> overrides = biomeOverrides();
        boolean colorsChanged = !initialOverrides.equals(overrides);
        if (colorsChanged) {
            WorldPreview.writeUserColorConfig(overrides.entrySet().stream().collect(Collectors.toMap(
                    Map.Entry::getKey,
                    entry -> new BiomeColorEntry(PreviewData.DataSource.CONFIG, entry.getValue().color(),
                            entry.getValue().cave(), entry.getValue().name()))));
        }
        WorldPreview.saveConfig();
        minecraft.gui.setScreen(lastScreen);
        if (colorsChanged) {
            previewContainer.patchColorData();
        } else if (!initialSampling.equals(SamplingSettings.current())) {
            previewContainer.refreshSettings();
        }
    }

    private Map<Identifier, CustomBiome> biomeOverrides() {
        return previewContainer.allBiomes().stream()
                .filter(entry -> entry.dataSource() == PreviewData.DataSource.CONFIG)
                .collect(Collectors.toMap(entry -> entry.entry().key().identifier(),
                        entry -> new CustomBiome(entry.color(), entry.isCave(), entry.name())));
    }

    private record CustomBiome(int color, boolean cave, String name) {}

    private record SamplingSettings(int threads, boolean fullLayers, boolean adjacentLayers, boolean structures,
                                    boolean heights, boolean intersections, boolean noise, boolean compression,
                                    int minY, int maxY, boolean visualRange, String colormap, int pixelsPerChunk,
                                    RenderSettings.SamplerType sampler, Identifier dimension) {
        private static SamplingSettings current() {
            WorldPreviewConfig cfg = WorldPreview.cfg();
            RenderSettings render = WorldPreview.renderSettings();
            return new SamplingSettings(cfg.numThreads(), cfg.buildFullVertChunk, cfg.backgroundSampleVertChunk,
                    cfg.sampleStructures, cfg.sampleHeightmap, cfg.sampleIntersections, cfg.storeNoiseSamples,
                    cfg.enableCompression, cfg.heightmapMinY, cfg.heightmapMaxY, cfg.onlySampleInVisualRange,
                    cfg.colorMap, render.pixelsPerChunk(), render.samplerType, render.dimension);
        }
    }

    @Override
    public void removed() {
        for (Tab tab : tabs) {
            if (tab instanceof AutoCloseable closeable) {
                try {
                    closeable.close();
                } catch (Exception e) {
                    WorldPreview.LOGGER.error("Failed to close tab {}", tab, e);
                }
            }
        }
        super.removed();
    }


}
