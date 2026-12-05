// Modified for Minecraft 26.3 Fabric in the OvOSSK fork with AI assistance. See NOTICE.
package dev.worldgen.world.preview.client.gui.screens;

import dev.worldgen.world.preview.WorldPreview;
import dev.worldgen.world.preview.backend.compat.LithostitchedCompat;
import dev.worldgen.world.preview.backend.storage.PreviewStorage;
import dev.worldgen.world.preview.client.gui.PreviewContainerDataProvider;
import dev.worldgen.world.preview.mixin.client.CreateWorldScreenAccessor;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.components.tabs.Tab;
import net.minecraft.client.gui.layouts.FrameLayout;
import net.minecraft.client.gui.layouts.Layout;
import net.minecraft.client.gui.navigation.ScreenRectangle;
import net.minecraft.client.gui.screens.worldselection.CreateWorldScreen;
import net.minecraft.client.gui.screens.worldselection.WorldCreationContext;
import net.minecraft.client.gui.screens.worldselection.WorldCreationUiState;
import net.minecraft.commands.Commands;
import net.minecraft.core.LayeredRegistryAccess;
import net.minecraft.core.Registry;
import net.minecraft.core.RegistryAccess;
import net.minecraft.core.registries.Registries;
import net.minecraft.server.permissions.PermissionSet;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.RegistryLayer;
import net.minecraft.server.WorldLoader;
import net.minecraft.server.packs.repository.PackRepository;
import net.minecraft.world.level.WorldDataConfiguration;
import net.minecraft.world.level.dimension.LevelStem;
import net.minecraft.world.level.levelgen.WorldDimensions;
import net.minecraft.world.level.levelgen.WorldGenSettings;
import net.minecraft.world.level.levelgen.WorldOptions;
import net.minecraft.world.level.levelgen.presets.WorldPreset;
import net.minecraft.world.level.levelgen.presets.WorldPresets;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.nio.file.Path;
import java.util.NoSuchElementException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Consumer;

import static dev.worldgen.world.preview.client.WorldPreviewComponents.TITLE;

public class PreviewTab implements Tab, AutoCloseable, PreviewContainerDataProvider {
    private final CreateWorldScreen createWorldScreen;
    private final WorldCreationUiState uiState;
    private final PreviewContainer previewContainer;
    private final FrameLayout layout = new FrameLayout();

    private final ExecutorService loadingExecutor = Executors.newFixedThreadPool(2, WorldPreview.PREVIEW_THREADS);

    public PreviewTab(CreateWorldScreen screen) {
        createWorldScreen = screen;
        uiState = screen.getUiState();
        previewContainer = new PreviewContainer(screen, this);
        previewContainer.widgets().forEach(layout::addChild);
    }

    @Override
    public @NotNull Component getTabTitle() {
        return TITLE;
    }

    @Override
    public @NotNull Component getTabExtraNarration() {
        return Component.empty();
    }

    @Override
    public void visitChildren(Consumer<AbstractWidget> consumer) {
        previewContainer.widgets().forEach(consumer);
    }

    @Override
    public Layout getLayout() {
        return layout;
    }

    @Override
    public void doLayout(ScreenRectangle screenRectangle) {
        previewContainer.doLayout(screenRectangle);
    }

    @Override
    public void close() {
        previewContainer.close();
        loadingExecutor.shutdownNow();
    }


    /**
     * Create a playground for mods to do their thing while minimizing the risk
     * to the real world creation stuff.
     */
    @Override
    public @Nullable WorldCreationContext previewWorldCreationContext() {
        WorldCreationContext wcContext = uiState.getSettings();
        WorldDataConfiguration worldDataConfiguration = wcContext.dataConfiguration();

        record Cookie(WorldGenSettings worldGenSettings) {}

        PackRepository packRepository = ((CreateWorldScreenAccessor) createWorldScreen).invokeGetDataPackSelectionSettings(worldDataConfiguration).getSecond();
        WorldLoader.PackConfig packConfig = new WorldLoader.PackConfig(packRepository, worldDataConfiguration, false, true);
        WorldLoader.InitConfig initConfig = new WorldLoader.InitConfig(packConfig, Commands.CommandSelection.INTEGRATED, PermissionSet.NO_PERMISSIONS);
        CompletableFuture<WorldCreationContext> completableFuture = WorldLoader.load(
                initConfig,
                dataLoadContext -> {
                    WorldDimensions worldDimensions;
                    try {
                        // If a WorldPreset is available, use it to generate the dimensions
                        ResourceKey<WorldPreset> worldPresetKey = uiState.getWorldType().preset().unwrapKey().orElseThrow();
                        WorldPreset worldPreset = dataLoadContext.datapackWorldRegistries().lookupOrThrow(Registries.WORLD_PRESET).getOrThrow(worldPresetKey).value();
                        worldDimensions = worldPreset.createWorldDimensions();
                    } catch(NullPointerException | NoSuchElementException | IllegalStateException ex) {
                        // Otherwise, create the dimensions using the world data (necessary if re-creating a world)
                        worldDimensions = WorldPresets.createNormalWorldDimensions(dataLoadContext.datapackWorldRegistries());
                    }
                    WorldGenSettings worldGenSettings = new WorldGenSettings(wcContext.options(), worldDimensions);
                    return new WorldLoader.DataLoadOutput<>(
                            new Cookie(worldGenSettings),
                            dataLoadContext.datapackDimensions()
                    );
                }
                ,
                (closeableResourceManager, reloadableServerResources, layeredRegistryAccess, cookie) -> {
                    closeableResourceManager.close();
                    return new WorldCreationContext(cookie.worldGenSettings, layeredRegistryAccess, reloadableServerResources, worldDataConfiguration);
                },
                loadingExecutor,
                loadingExecutor
        );

        try {
            WorldCreationContext result = completableFuture.get();
            // Lithostitched only applies at server start, so do it here before the biome source is built.
            WorldDimensions.Complete worldDimensions = result.selectedDimensions().bake(result.datapackDimensions());
            LithostitchedCompat.apply(result.worldgenLoadContext(), worldDimensions.dimensions(), result.options().seed());
            return result;
        } catch (InterruptedException | ExecutionException e) {
            throw new RuntimeException(e);
        }
    }

    @Override
    public Path cacheDir() {
        final Path previewDir = WorldPreview.CONFIG_FOLDER.resolve("world-preview");
        previewDir.toFile().mkdirs();
        return previewDir;
    }

    @Override
    public void storePreviewStorage(long seed, PreviewStorage storage, String cacheKey) {
        if (!WorldPreview.cfg().cacheInNew) {
            return;
        }
        writeCacheFile(storage, cacheDir().resolve(seed + "-" + cacheKey + ".zip"));
    }

    @Override
    public PreviewStorage loadPreviewStorage(long seed, int yMin, int yMax, String cacheKey) {
        if (!WorldPreview.cfg().cacheInNew) {
            return new PreviewStorage(yMin, yMax);
        }

        return readCacheFile(yMin, yMax, cacheDir().resolve(seed + "-" + cacheKey + ".zip"));
    }

    public PreviewContainer mainScreenWidget() {
        return previewContainer;
    }

    @Override
    public void registerSettingsChangeListener(Runnable listener) {
        uiState.addListener(x -> listener.run());
    }

    @Override
    public String seed() {
        return uiState.getSeed();
    }

    @Override
    public void updateSeed(String newSeed) {
        uiState.setSeed(newSeed);
    }

    @Override
    public boolean seedIsEditable() {
        return true;
    }

    @Override
    public @Nullable Path tempDataPackDir() {
        return ((CreateWorldScreenAccessor) createWorldScreen).invokeGetOrCreateTempDataPackDir();
    }

    @Override
    public @Nullable MinecraftServer minecraftServer() {
        return null;
    }

    @Override
    public WorldOptions worldOptions(@Nullable WorldCreationContext wcContext) {
        if (wcContext == null) throw new AssertionError();
        return wcContext.options();
    }

    @Override
    public WorldDataConfiguration worldDataConfiguration(@Nullable WorldCreationContext wcContext) {
        if (wcContext == null) throw new AssertionError();
        return wcContext.dataConfiguration();
    }

    @Override
    public RegistryAccess.Frozen registryAccess(@Nullable WorldCreationContext wcContext) {
        if (wcContext == null) throw new AssertionError();
        return wcContext.worldgenLoadContext();
    }

    @Override
    public Registry<LevelStem> levelStemRegistry(@Nullable WorldCreationContext wcContext) {
        if (wcContext == null) throw new AssertionError();
        WorldDimensions.Complete worldDimensions = wcContext.selectedDimensions().bake(wcContext.datapackDimensions());
        return worldDimensions.dimensions();
    }

    @Override
    public LayeredRegistryAccess<RegistryLayer> layeredRegistryAccess(@Nullable WorldCreationContext wcContext) {
        if (wcContext == null) throw new AssertionError();
        WorldDimensions.Complete worldDimensions = wcContext.selectedDimensions().bake(wcContext.datapackDimensions());
        return wcContext
                .worldgenRegistries()
                .replaceFrom(RegistryLayer.DIMENSIONS, worldDimensions.dimensionsRegistryAccess());
    }
}
