// Modified for Minecraft 26.3 Fabric in the OvOSSK fork with AI assistance. See NOTICE.
package dev.worldgen.world.preview.backend.worker;

import dev.worldgen.world.preview.backend.color.PreviewData;
import dev.worldgen.world.preview.backend.sampler.ChunkSampler;
import dev.worldgen.world.preview.backend.storage.PreviewStorage;
import net.minecraft.core.BlockPos;
import net.minecraft.core.QuartPos;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.Aquifer;
import net.minecraft.world.level.levelgen.NoiseChunk;
import net.minecraft.world.level.levelgen.NoiseGeneratorSettings;
import net.minecraft.world.level.levelgen.NoiseSettings;
import net.minecraft.world.level.levelgen.densityfunction.DensitySampler;
import net.minecraft.world.level.levelgen.densityfunction.DensityVolume;
import net.minecraft.world.level.levelgen.densityfunction.ScopedDensityBuffer;

import java.util.ArrayList;
import java.util.List;

public class IntersectionWorkUnit extends WorkUnit {
    private final ChunkSampler sampler;
    private final int numChunks;
    private final int yStride;

    public IntersectionWorkUnit(
            ChunkSampler sampler,
            SampleUtils sampleUtils,
            ChunkPos chunkPos,
            int numChunks,
            PreviewData previewData,
            int yStride
    ) {
        super(sampleUtils, chunkPos, previewData, 0);
        this.sampler = sampler;
        this.numChunks = numChunks;
        this.yStride = yStride;
    }

    @Override
    protected List<WorkResult> doWork() {
        final NoiseGeneratorSettings generator = sampleUtils.noiseGeneratorSettings();
        if (generator == null || isCanceled()) {
            return List.of();
        }

        final NoiseSettings noise = generator.noiseSettings();
        final int minY = noise.minY();
        final int maxY = minY + noise.height();
        final int sampledLayers = Math.ceilDiv(noise.height(), yStride);
        final int stride = sampler.blockStride();
        final int columns = Math.ceilDiv(numChunks * 16, stride);
        final int stripWidth = Math.ceilDiv(16, stride);

        final List<WorkResult> results = new ArrayList<>((maxY - minY) / yStride + 1);
        for (int y = minY; y <= maxY; y += yStride) {
            results.add(new WorkResult(this, QuartPos.fromBlock(y),
                    y == this.y ? primarySection : storage.section4(chunkPos, y, flags()),
                    new ArrayList<>(numChunks * numChunks * 16), List.of()));
        }

        final BlockPos.MutableBlockPos position = new BlockPos.MutableBlockPos();
        try (NoiseChunk chunk = sampleUtils.getNoiseChunk(chunkPos, numChunks)) {
            final Aquifer aquifer = chunk.aquifer();
            final DensitySampler.Bound terrain = chunk.cachingSamplers().get(generator.noiseRouter().finalDensity());
            for (int offset = 0; offset < columns && !isCanceled(); offset += stripWidth) {
                final DensityVolume volume = new DensityVolume(
                        Math.min(stripWidth, columns - offset), sampledLayers, columns,
                        chunkPos.getMinBlockX() + offset * stride, minY, chunkPos.getMinBlockZ(),
                        stride, yStride, stride);
                try (ScopedDensityBuffer density = terrain.sampleVolume(volume)) {
                    for (int x = 0; x < volume.sizeX() && !isCanceled(); ++x) {
                        final int blockX = volume.blockX(x);
                        for (int z = 0; z < columns && !isCanceled(); ++z) {
                            final int blockZ = volume.blockZ(z);
                            short previousColor = 0;
                            for (int layer = 0; layer < results.size(); ++layer) {
                                final int layerY = minY + layer * yStride;
                                final int sampleY = Math.min(layerY, maxY - 1);
                                final float value = layer < sampledLayers
                                        ? density.get(volume.indexUnchecked(x, layer, z))
                                        : terrain.sampleValue(blockX, sampleY, blockZ);
                                BlockState state = aquifer.computeSubstance(blockX, sampleY, blockZ, value);
                                if (state == null) {
                                    state = generator.defaultBlock();
                                }
                                final short color = (short) state.getMapColor(null, null).id;
                                final short visibleColor = color == 0 && previousColor > 0 ? (short) -previousColor : color;
                                position.set(blockX, layerY, blockZ);
                                sampler.expandRaw(position, visibleColor, results.get(layer));
                                previousColor = color;
                            }
                        }
                    }
                }
            }
        }
        return results;
    }

    @Override
    public long flags() {
        return PreviewStorage.FLAG_INTERSECT;
    }
}
