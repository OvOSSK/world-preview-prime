// Modified for Minecraft 26.3 Fabric in the OvOSSK fork with AI assistance. See NOTICE.
package dev.worldgen.world.preview.backend.worker;

import dev.worldgen.world.preview.WorldPreviewConfig;
import dev.worldgen.world.preview.backend.color.PreviewData;
import dev.worldgen.world.preview.backend.sampler.ChunkSampler;
import dev.worldgen.world.preview.backend.storage.PreviewStorage;
import net.minecraft.core.BlockPos;
import net.minecraft.core.QuartPos;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.levelgen.NoiseChunk;
import net.minecraft.world.level.levelgen.NoiseGeneratorSettings;
import net.minecraft.world.level.levelgen.NoiseSettings;
import net.minecraft.world.level.levelgen.densityfunction.DensitySampler;
import net.minecraft.world.level.levelgen.densityfunction.DensityVolume;
import net.minecraft.world.level.levelgen.densityfunction.ScopedDensityBuffer;

import java.util.ArrayList;
import java.util.List;

public class HeightmapWorkUnit extends WorkUnit {
    private final ChunkSampler sampler;
    private final int numChunks;

    public HeightmapWorkUnit(ChunkSampler sampler, SampleUtils sampleUtils, ChunkPos chunkPos, int numChunks, PreviewData previewData) {
        super(sampleUtils, chunkPos, previewData, 0);
        this.sampler = sampler;
        this.numChunks = numChunks;
    }

    @Override
    protected List<WorkResult> doWork() {
        final WorkResult result = new WorkResult(this, QuartPos.fromBlock(0), primarySection,
                new ArrayList<>(numChunks * numChunks * 16), List.of());
        final NoiseGeneratorSettings generator = sampleUtils.noiseGeneratorSettings();
        if (generator == null || !Heightmap.Types.OCEAN_FLOOR_WG.isOpaque().test(generator.defaultBlock())) {
            return List.of(result);
        }

        final NoiseSettings noise = generator.noiseSettings();
        final WorldPreviewConfig config = workManager.config();
        final int noiseMaxY = noise.minY() + noise.height() - 1;
        final int minY = config.onlySampleInVisualRange ? Math.max(noise.minY(), config.heightmapMinY) : noise.minY();
        final int maxY = config.onlySampleInVisualRange ? Math.min(noiseMaxY, config.heightmapMaxY) : noiseMaxY;
        if (maxY < minY || isCanceled()) {
            return List.of(result);
        }

        final int stride = sampler.blockStride();
        final int blockSpan = numChunks * 16;
        final int columns = Math.ceilDiv(blockSpan, stride);
        final int stripWidth = Math.ceilDiv(16, stride);
        final BlockPos.MutableBlockPos position = new BlockPos.MutableBlockPos();

        try (NoiseChunk chunk = sampleUtils.getNoiseChunk(chunkPos, numChunks)) {
            final DensitySampler.Bound terrain = chunk.cachingSamplers().get(generator.noiseRouter().finalDensity());
            for (int offset = 0; offset < columns && !isCanceled(); offset += stripWidth) {
                final DensityVolume volume = new DensityVolume(
                        Math.min(stripWidth, columns - offset), maxY - minY + 1, columns,
                        chunkPos.getMinBlockX() + offset * stride, minY, chunkPos.getMinBlockZ(),
                        stride, 1, stride);
                try (ScopedDensityBuffer density = terrain.sampleVolume(volume)) {
                    for (int x = 0; x < volume.sizeX() && !isCanceled(); ++x) {
                        for (int z = 0; z < columns && !isCanceled(); ++z) {
                            for (int y = volume.sizeY() - 1; y >= 0; --y) {
                                if (density.get(volume.indexUnchecked(x, y, z)) > 0) {
                                    position.set(volume.blockX(x), 0, volume.blockZ(z));
                                    sampler.expandRaw(position, (short) (volume.blockY(y) + 1), result);
                                    break;
                                }
                            }
                        }
                    }
                }
            }
        }
        return List.of(result);
    }

    @Override
    public long flags() {
        return PreviewStorage.FLAG_HEIGHT;
    }
}
