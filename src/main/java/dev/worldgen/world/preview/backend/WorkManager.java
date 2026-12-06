// Modified for Minecraft 26.3 Fabric in the OvOSSK fork with AI assistance. See NOTICE.
package dev.worldgen.world.preview.backend;

import dev.worldgen.world.preview.RenderSettings;
import dev.worldgen.world.preview.WorldPreview;
import dev.worldgen.world.preview.WorldPreviewConfig;
import dev.worldgen.world.preview.backend.color.PreviewData;
import dev.worldgen.world.preview.backend.sampler.ChunkSampler;
import dev.worldgen.world.preview.backend.storage.PreviewSection;
import dev.worldgen.world.preview.backend.storage.PreviewStorage;
import dev.worldgen.world.preview.backend.storage.PreviewStorageCacheManager;
import dev.worldgen.world.preview.backend.worker.*;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import it.unimi.dsi.fastutil.longs.LongSet;
import net.minecraft.core.BlockPos;
import net.minecraft.core.LayeredRegistryAccess;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.RegistryLayer;
import net.minecraft.server.packs.resources.ResourceManager;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.LevelHeightAccessor;
import net.minecraft.world.level.WorldDataConfiguration;
import net.minecraft.world.level.biome.BiomeSource;
import net.minecraft.world.level.chunk.ChunkGenerator;
import net.minecraft.world.level.dimension.DimensionType;
import net.minecraft.world.level.dimension.LevelStem;
import net.minecraft.world.level.levelgen.WorldOptions;
import org.jetbrains.annotations.Nullable;

import java.io.IOException;
import java.net.Proxy;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Comparator;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.BiFunction;

import static dev.worldgen.world.preview.WorldPreview.LOGGER;

public class WorkManager {
    public static final int Y_BLOCK_SHIFT = 3;
    public static final int Y_BLOCK_STRIDE = 1 << Y_BLOCK_SHIFT;

    private final Object completedSynchro = new Object();
    private final AtomicLong resultRevision = new AtomicLong();

    private WorldOptions worldOptions;
    private LevelStem levelStem;
    private DimensionType dimensionType;
    private ChunkGenerator chunkGenerator;
    private BiomeSource biomeSource;
    private ChunkSampler chunkSampler;
    private SampleUtils sampleUtils;

    private PreviewData previewData;
    private PreviewStorage previewStorage;
    private PreviewStorageCacheManager previewStorageCacheManager;
    private final RenderSettings renderSettings;
    private final WorldPreviewConfig config;

    private final List<WorkBatch> currentBatches = new ArrayList<>();
    private final List<Future<?>> futures = new ArrayList<>();
    private final ExecutorService lifecycleExecutor = Executors.newSingleThreadExecutor(WorldPreview.PREVIEW_THREADS);
    private Future<?> queueFuture;

    private ExecutorService executorService;
    private ExecutorService queueChunksService;

    private ChunkPos lastQueuedTopLeft;
    private ChunkPos lastQueuedBotRight;
    private int lastY;
    private RenderSettings.RenderMode lastMode;
    private String cacheKey;

    private volatile boolean shouldEarlyAbortQueuing = false;

    public WorkManager(RenderSettings renderSettings, WorldPreviewConfig config) {
        this.config = config;
        this.renderSettings = renderSettings;
    }

    public long resultRevision() {
        return resultRevision.get();
    }

    public Executor lifecycleExecutor() {
        return lifecycleExecutor;
    }

    public synchronized void changeWorldGenState(
            LevelStem _levelStem,
            LayeredRegistryAccess<RegistryLayer> _registryAccess,
            PreviewData _previewData,
            WorldOptions _worldOptions,
            WorldDataConfiguration _worldDataConfiguration,
            PreviewStorageCacheManager _previewStorageCacheManager,
            String _cacheKey,
            Proxy proxy,
            @Nullable Path tempDataPackDir,
            @Nullable MinecraftServer server
    ) {
        cancel();
        worldOptions = _worldOptions;
        levelStem = _levelStem;
        dimensionType = levelStem.type().value();
        chunkGenerator = levelStem.generator();
        biomeSource = chunkGenerator.getBiomeSource();
        previewStorageCacheManager = _previewStorageCacheManager;
        cacheKey = _cacheKey;
        chunkSampler = renderSettings.samplerType.create(renderSettings.quartStride());
        previewData = _previewData;

        LevelHeightAccessor levelHeightAccessor = LevelHeightAccessor.create(dimensionType.minY(), dimensionType.height());
        try {
            if (server == null) {
                sampleUtils = new SampleUtils(
                        biomeSource,
                        chunkGenerator,
                        _registryAccess,
                        worldOptions,
                        levelStem,
                        levelHeightAccessor,
                        _worldDataConfiguration,
                        proxy,
                        tempDataPackDir
                );
            } else {
                sampleUtils = new SampleUtils(
                        server,
                        biomeSource,
                        chunkGenerator,
                        worldOptions,
                        levelStem,
                        levelHeightAccessor
                );
            }
        } catch (IOException e) {
            throw new RuntimeException(e);
        }
    }

    /**
     * Load cached samples and start the workers after the generator has been initialized.
     */
    public void postChangeWorldGenState() {
        previewStorage = previewStorageCacheManager.loadPreviewStorage(worldOptions.seed(), yMin(), yMax(), cacheKey);

        // Only create the executors at the end to ensure that there are no
        // null pointer exceptions
        executorService = Executors.newFixedThreadPool(config.numThreads(), WorldPreview.PREVIEW_THREADS);
        queueChunksService = Executors.newSingleThreadExecutor(WorldPreview.PREVIEW_THREADS);
    }

    private void shutdownExecutors() {
        if (executorService == null) {
            return;
        }

        shouldEarlyAbortQueuing = true;

        synchronized (currentBatches) {
            currentBatches.forEach(WorkBatch::cancel);
            currentBatches.clear();
        }
        try {
            if (queueFuture != null) {
                queueFuture.get();
            }
            synchronized (currentBatches) {
                currentBatches.forEach(WorkBatch::cancel);
                currentBatches.clear();
            }
            synchronized (futures) {
                for (Future<?> future : futures) {
                    future.get();
                }
            }
        } catch (InterruptedException | ExecutionException e) {
            Thread.currentThread().interrupt();
            throw new RuntimeException(e);
        }

        executorService.shutdownNow();
        queueChunksService.shutdownNow();
    }

    public void cancel() {
        shutdownExecutors();

        Executor serverThreadPoolExecutor = WorldPreview.serverThreadPoolExecutor();
        if (sampleUtils != null) {
            try {
                if (serverThreadPoolExecutor != null) {
                    CompletableFuture.runAsync(() -> {
                        try {
                            sampleUtils.close();
                        } catch (Exception e) {
                            throw new RuntimeException(e);
                        }
                    }, serverThreadPoolExecutor).get();
                } else {
                    sampleUtils.close();
                }
            } catch (Exception e) {
                throw new RuntimeException(e);
            }
        }

        if (previewStorage != null) {
            previewStorageCacheManager.storePreviewStorage(worldOptions.seed(), previewStorage, cacheKey);
        }

        worldOptions = null;
        levelStem = null;
        dimensionType = null;
        chunkGenerator = null;
        sampleUtils = null;
        previewStorage = null;
        lastQueuedTopLeft = null;
        lastQueuedBotRight = null;
        lastY = Integer.MIN_VALUE;
        lastMode = null;
        queueFuture = null;
        futures.clear();
        executorService = null;
        queueChunksService = null;
        previewStorageCacheManager = null;
    }

    public void queueRange(BlockPos topLeftBlock, BlockPos bottomRightBlock, RenderSettings.RenderMode mode) {
        final ChunkPos topLeft = ChunkPos.containing(topLeftBlock);
        final ChunkPos bottomRight = ChunkPos.containing(bottomRightBlock);
        if (executorService == null || sampleUtils == null ||
                (
                        topLeft.equals(lastQueuedTopLeft)
                        && bottomRight.equals(lastQueuedBotRight)
                        && mode == lastMode
                        && !shouldEarlyAbortQueuing
                        && (topLeftBlock.getY() == lastY || config.buildFullVertChunk)
                )
        ) {
            return;
        }

        // Only have one in queue
        if (queueFuture != null && !queueFuture.isDone()) {
            // Signal the current queue algorithm to hurry up and skip
            // queueing more work units / batches since they will be canceled
            // the next run anyway.
            shouldEarlyAbortQueuing = true;
            return;
        }

        // Now, that we are definitely queueing, remember the last values
        lastQueuedTopLeft = topLeft;
        lastQueuedBotRight = bottomRight;
        lastY = topLeftBlock.getY();
        lastMode = mode;
        shouldEarlyAbortQueuing = false;
        queueFuture = queueChunksService.submit(() -> {
            try {
                queueRangeReal(topLeftBlock, bottomRightBlock, mode);
            } catch (RuntimeException e) {
                LOGGER.error("Failed to queue preview samples", e);
            }
        });
    }

    private void queueRangeReal(BlockPos topLeftBlock, BlockPos bottomRightBlock, RenderSettings.RenderMode mode) {
        final Instant start = Instant.now();
        final ChunkPos topLeft = ChunkPos.containing(topLeftBlock);
        final ChunkPos bottomRight = ChunkPos.containing(bottomRightBlock);

        // Cancel current batches
        synchronized (currentBatches) {
            currentBatches.forEach(WorkBatch::cancel);
            currentBatches.clear();
        }
        synchronized (futures) {
            for (Future<?> f : futures) {
                try {
                    f.get();
                } catch (InterruptedException | ExecutionException e) {
                    throw new RuntimeException(e);
                }
            }
            futures.clear();
        }

        if (shouldEarlyAbortQueuing) {
            return;
        }

        // Calculate new batches
        final List<ChunkPos> chunks = new ArrayList<>(ChunkPos.rangeClosed(topLeft, bottomRight).toList());
        int centerX = (topLeft.x() + bottomRight.x()) / 2;
        int centerZ = (topLeft.z() + bottomRight.z()) / 2;
        chunks.sort(Comparator.comparingInt(pos -> Math.abs(pos.x() - centerX) + Math.abs(pos.z() - centerZ)));
        int units = 0;

        // Main biomes
        units += queueForLevel(chunks, topLeftBlock.getY(), 4096, this::workUnitFactory);

        // Structures
        if (config.sampleStructures && !shouldEarlyAbortQueuing) {
            units += queueForLevel(chunks, 0, 256, (pos, y) -> new StructStartWorkUnit(sampleUtils, pos, previewData));
        }

        // Height map
        boolean sampleHeightmap = config.sampleHeightmap && mode == RenderSettings.RenderMode.HEIGHTMAP;
        if (sampleHeightmap && !shouldEarlyAbortQueuing && sampleUtils.noiseGeneratorSettings() != null) {
            LongSet queuedChunks = new LongOpenHashSet(chunks.size());
            List<ChunkPos> heightMapChunks = new ArrayList<>(chunks.size());
            final int sectionSizeExponent = PreviewSection.SHIFT - PreviewSection.QUART_TO_SECTION_SHIFT;
            final int numChunks = PreviewSection.SECTION_SIZE >> (sectionSizeExponent - 4);
            for (ChunkPos c : chunks) {
                ChunkPos shifted = new ChunkPos((c.x() >> 4) << 4, (c.z() >> 4) << 4);
                if (queuedChunks.add(shifted.pack())) {
                    heightMapChunks.add(shifted);
                }
            }
            units += queueForLevel(heightMapChunks, 0, 1, (pos, y) -> new HeightmapWorkUnit(chunkSampler, sampleUtils, pos, numChunks, previewData));
        } else if (sampleHeightmap && !shouldEarlyAbortQueuing) {
            units += queueForLevel(chunks, 0, 64, (pos, y) -> new SlowHeightmapWorkUnit(chunkSampler, sampleUtils, pos, previewData));
        }

        // Intersections
        boolean sampleIntersections = config.sampleIntersections && mode == RenderSettings.RenderMode.INTERSECTIONS;
        if (sampleIntersections && !shouldEarlyAbortQueuing && sampleUtils.noiseGeneratorSettings() != null) {
            LongSet queuedChunks = new LongOpenHashSet(chunks.size());
            List<ChunkPos> intersectChunks = new ArrayList<>(chunks.size());
            final int sectionSizeExponent = PreviewSection.SHIFT - PreviewSection.QUART_TO_SECTION_SHIFT;
            final int numChunks = PreviewSection.SECTION_SIZE >> (sectionSizeExponent - 4);
            for (ChunkPos c : chunks) {
                ChunkPos shifted = new ChunkPos((c.x() >> 4) << 4, (c.z() >> 4) << 4);
                if (queuedChunks.add(shifted.pack())) {
                    intersectChunks.add(shifted);
                }
            }
            units += queueForLevel(intersectChunks, 0, 1, (pos, y) -> new IntersectionWorkUnit(chunkSampler, sampleUtils, pos, numChunks, previewData, Y_BLOCK_STRIDE));
        } else if (sampleIntersections && !shouldEarlyAbortQueuing) {
            units += queueForLevel(chunks, 0, 64, (pos, y) -> new SlowIntersectionWorkUnit(chunkSampler, sampleUtils, pos, previewData, yMin(), yMax(), Y_BLOCK_STRIDE));
        }

        // Now sample adjacent levels
        if (config.backgroundSampleVertChunk && !config.buildFullVertChunk) {
            for (int y : genAdjacentYLevels(topLeftBlock.getY())) {
                if (shouldEarlyAbortQueuing) {
                    break;
                }
                units += queueForLevel(chunks, y, 4096, this::workUnitFactory);
            }
        }

        /* Compression debug code
        if (units == 0) {
            List<Short> x = previewStorage.compressionStatistics();
            LOGGER.info("Compression statistics: {}", Arrays.toString(x.toArray()));
        }
         */

        final Instant end = Instant.now();
        LOGGER.debug(
                "Queued {} chunks for generation using {} batches [{} ms] {}",
                units,
                currentBatches.size(),
                Duration.between(start, end).abs().toMillis(),
                shouldEarlyAbortQueuing ? "{early abort}" : ""
        );
    }

    private WorkUnit workUnitFactory(ChunkPos pos, int y) {
        if (config.buildFullVertChunk) {
            return new FullChunkWorkUnit(chunkSampler, pos, sampleUtils, previewData, yMin(), yMax(), Y_BLOCK_STRIDE);
        } else {
            return new LayerChunkWorkUnit(chunkSampler, pos, sampleUtils, previewData, y);
        }
    }

    private int queueForLevel(List<ChunkPos> chunks, int y, int maxBatchSize, BiFunction<ChunkPos, Integer, WorkUnit> workUnitFactoryFunc) {
        WorkUnit[] toQueue = new WorkUnit[chunks.size()];
        int size = 0;
        synchronized (completedSynchro) {
            for (ChunkPos chunkPos : chunks) {
                WorkUnit workUnit = workUnitFactoryFunc.apply(chunkPos, y);
                if (workUnit.isCompleted()) {
                    continue;
                }
                toQueue[size++] = workUnit;
            }
        }

        if (size == 0) {
            return 0;
        }

        // Batch to reduce threading overhead
        int batchSize = maxBatchSize == 1 ? 1 : Math.max(8, Math.min(maxBatchSize, size / 4096));
        WorkBatch[] batches = new WorkBatch[batchSize == 1 ? size : (size / batchSize) + 1];
        if (batchSize > 1) {
            int batchIdx = 0;
            batches[batchIdx] = new WorkBatch(new ArrayList<>(batchSize), completedSynchro, previewData, resultRevision::incrementAndGet);
            for (int i = 0; i < size; ++i) {
                batches[batchIdx].workUnits.add(toQueue[i]);
                if (batches[batchIdx].workUnits.size() >= batchSize) {
                    batches[++batchIdx] = new WorkBatch(new ArrayList<>(batchSize), completedSynchro, previewData, resultRevision::incrementAndGet);
                }
            }
        } else {
            for (int i = 0; i < size; ++i) {
                batches[i] = new WorkBatch(List.of(toQueue[i]), completedSynchro, previewData, resultRevision::incrementAndGet);
            }
        }

        // Submit and store
        synchronized (futures) {
            for (WorkBatch batch : batches) {
                futures.add(executorService.submit(batch::process));
            }
        }
        synchronized (currentBatches) {
            currentBatches.addAll(Arrays.asList(batches));
        }

        return size;
    }

    private List<Integer> genAdjacentYLevels(int y) {
        final int yMin = yMin();
        final int yMax = yMax();

        final List<Integer> res = new ArrayList<>();

        final int max = dimensionType.height() / Y_BLOCK_STRIDE + 1; // Full height
        for (int i = 1; i <= max; ++i) {
            int y1 = y + i * Y_BLOCK_STRIDE;
            int y2 = y - i * Y_BLOCK_STRIDE;
            if (y2 >= yMin) {
                res.add(y2);
            }
            if (y1 <= yMax) {
                res.add(y1);
            }
            if (y1 > yMax && y2 < yMin) {
                break;
            }
        }

        return res;
    }

    public int yMin() {
        return dimensionType == null ? 0 : dimensionType.minY();
    }

    public int yMax() {
        return yMin() + (dimensionType == null ? 256 : dimensionType.height());
    }

    public int highestSampleY() {
        int min = yMin();
        return min + (yMax() - min - 1) / Y_BLOCK_STRIDE * Y_BLOCK_STRIDE;
    }

    public PreviewStorage previewStorage() {
        return previewStorage;
    }

    public boolean isSetup() {
        return executorService != null;
    }

    public WorldPreviewConfig config() {
        return config;
    }

    /**
     * This resource manager can access images in datapacks, while the
     * one provided in the GUI Minecraft class can't.
     */
    public ResourceManager sampleResourceManager() {
        return sampleUtils.resourceManager();
    }

    public SampleUtils sampleUtils() {
        return sampleUtils;
    }
}
