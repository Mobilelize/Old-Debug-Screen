package net.mobilelize.oldf3screen.client.debug;

import net.minecraft.client.MinecraftClient;
import net.minecraft.util.hit.HitResult;
import net.minecraft.util.math.ChunkPos;
import net.minecraft.world.chunk.WorldChunk;
import org.jetbrains.annotations.Nullable;

/**
 * Snapshot of DebugHud state for one frame, built by DebugHudMixin and consumed by OldDebugHudProvider.
 *
 * chunkPos / clientChunk / serverChunk are null when hasReducedDebugInfo() is true
 * (the reduced path doesn't need chunk data).
 * allocationRate is 0 for the left-text context where it is unused.
 */
public record DebugHudContext(
        MinecraftClient client,
        HitResult blockHit,
        HitResult fluidHit,
        @Nullable ChunkPos chunkPos,
        @Nullable WorldChunk clientChunk,
        @Nullable WorldChunk serverChunk,
        long allocationRate
) {}
