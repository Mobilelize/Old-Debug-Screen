package net.mobilelize.oldf3screen.client.debug;

import com.mojang.blaze3d.platform.GLX;
import com.mojang.blaze3d.systems.DeviceInfo;
import com.mojang.blaze3d.systems.GpuDevice;
import com.mojang.blaze3d.systems.RenderSystem;
import net.fabricmc.api.EnvType;
import net.fabricmc.api.Environment;
import net.minecraft.ChatFormatting;
import net.minecraft.SharedConstants;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.util.Mth;
import net.minecraft.world.DifficultyInstance;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.LightLayer;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

@Environment(EnvType.CLIENT)
public final class OldDebugHudProvider {

    private OldDebugHudProvider() {}

    public static List<String> getLeftText(DebugHudContext ctx) {
        Minecraft client = ctx.client();
        List<String> lines = new ArrayList<>();

        Entity entity = client.getCameraEntity();
        if (entity == null || client.level == null) {
            return lines;
        }

        ClientPacketListener connection = client.getConnection();
        String brand = connection != null ? connection.serverBrand() : "N/A";

        lines.add("Minecraft " + SharedConstants.getCurrentVersion().name()
                + " (" + client.getLaunchedVersion() + "/fabric/Fabric)");
        lines.add(client.getFps() + " fps");
        lines.add("\"" + brand + "\" server");
        lines.add("C: " + client.levelRenderer.visibleSections().size() + " visible chunks");
        lines.add("E: " + client.level.getEntityCount());
        lines.add("P: " + safe(client.particleEngine.countParticles()) + ". T: " + client.level.getEntityCount());
        lines.add(client.level.gatherChunkSourceStats());

        if (client.showOnlyReducedInfo()) {
            BlockPos bp = entity.blockPosition();
            lines.add("");
            lines.add(String.format(Locale.ROOT, "Chunk-relative: %d %d %d",
                    bp.getX() & 15, bp.getY() & 15, bp.getZ() & 15));
            return lines;
        }

        BlockPos bp = entity.blockPosition();
        ChunkPos cp = ctx.chunkPos();
        Direction direction = entity.getDirection();

        lines.add(client.level.dimension().identifier() + " FC: 0");
        lines.add("");
        lines.add(String.format(Locale.ROOT, "XYZ: %.3f / %.5f / %.3f",
                entity.getX(), entity.getY(), entity.getZ()));
        lines.add(String.format(Locale.ROOT, "Block: %d %d %d [%d %d %d]",
                bp.getX(), bp.getY(), bp.getZ(), bp.getX() & 15, bp.getY() & 15, bp.getZ() & 15));
        if (cp != null) {
            lines.add(String.format(Locale.ROOT, "Chunk: %d %d %d [%d %d in r.%d.%d.mca]",
                    cp.x(), bp.getY() >> 4, cp.z(),
                    cp.getRegionLocalX(), cp.getRegionLocalZ(), cp.getRegionX(), cp.getRegionZ()));
        }
        lines.add(String.format(Locale.ROOT, "Facing: %s (%s) (%.1f / %.1f)",
                direction.getName(), facingDescription(direction), Mth.wrapDegrees(entity.getYRot()), entity.getXRot()));

        LevelChunk chunk = ctx.clientChunk();
        if (chunk == null || chunk.isEmpty()) {
            lines.add("Waiting for chunk...");
        } else {
            int skyLight = client.level.getBrightness(LightLayer.SKY, bp);
            int blockLight = client.level.getBrightness(LightLayer.BLOCK, bp);
            lines.add("Client Light: " + Math.max(skyLight, blockLight) + " (" + skyLight + " sky, " + blockLight + " block)");
            lines.add("Biome: " + client.level.getBiome(bp).unwrapKey()
                    .map(key -> key.identifier().toString()).orElse("[unregistered]"));
        }

        long gameTime = client.level.getLevelData().getGameTime();
        DifficultyInstance difficulty = new DifficultyInstance(
                client.level.getLevelData().getDifficulty(), gameTime, chunk != null ? chunk.getInhabitedTime() : 0L, 0.0F);
        lines.add(String.format(Locale.ROOT, "Local Difficulty: %.2f // %.2f (Day %d)",
                difficulty.getEffectiveDifficulty(), difficulty.getSpecialMultiplier(), gameTime / 24000L));
        if (ctx.blockHit().getType() == HitResult.Type.BLOCK) {
            BlockPos hitPos = ((BlockHitResult) ctx.blockHit()).getBlockPos();
            lines.add(String.format(Locale.ROOT, "Looking at block: %d %d %d",
                    hitPos.getX(), hitPos.getY(), hitPos.getZ()));
        }
        lines.add("Sounds: " + safe(client.getSoundManager().getChannelDebugString()));
        return lines;
    }

    public static List<String> getRightText(DebugHudContext ctx) {
        Minecraft client = ctx.client();
        List<String> lines = new ArrayList<>();

        long maxMem = Runtime.getRuntime().maxMemory();
        long totalMem = Runtime.getRuntime().totalMemory();
        long freeMem = Runtime.getRuntime().freeMemory();
        long usedMem = totalMem - freeMem;

        lines.add(String.format(Locale.ROOT, "Java: %s", System.getProperty("java.version")));
        lines.add(String.format(Locale.ROOT, "Mem: %2d%% %03d/%03dMB",
                usedMem * 100L / maxMem, toMiB(usedMem), toMiB(maxMem)));
        lines.add(String.format(Locale.ROOT, "Allocation rate: %03dMB/s", toMiB(ctx.allocationRate())));
        lines.add(String.format(Locale.ROOT, "Allocated: %2d%% %03dMB",
                totalMem * 100L / maxMem, toMiB(totalMem)));
        lines.add("");
        lines.add("CPU: " + GLX._getCpuInfo());
        lines.add("");
        lines.add(String.format(Locale.ROOT, "Display: %dx%d (%s)",
                client.getWindow().getWidth(), client.getWindow().getHeight(), gpuVendor()));
        lines.add(gpuRenderer());
        lines.add(gpuBackend() + " " + gpuVersion());

        if (client.showOnlyReducedInfo()) {
            return lines;
        }

        if (ctx.blockHit().getType() == HitResult.Type.BLOCK && client.level != null) {
            BlockPos bp = ((BlockHitResult) ctx.blockHit()).getBlockPos();
            BlockState state = client.level.getBlockState(bp);
            lines.add("");
            lines.add(ChatFormatting.UNDERLINE + "Targeted Block: " + bp.getX() + ", " + bp.getY() + ", " + bp.getZ());
            lines.add(state.getBlock().builtInRegistryHolder().key().identifier().toString());
            state.getValues().forEach(value -> lines.add(value.property().getName() + ": " + value.valueName()));
        }

        Entity targeted = client.crosshairPickEntity;
        if (targeted != null) {
            lines.add("");
            lines.add(ChatFormatting.UNDERLINE + "Targeted Entity");
            lines.add(targeted.getType().builtInRegistryHolder().key().identifier().toString());
        }

        return lines;
    }

    private static String facingDescription(Direction direction) {
        return switch (direction) {
            case NORTH -> "Towards negative Z";
            case SOUTH -> "Towards positive Z";
            case WEST -> "Towards negative X";
            case EAST -> "Towards positive X";
            default -> "Invalid";
        };
    }

    private static long toMiB(long bytes) {
        return bytes / 1024L / 1024L;
    }

    private static String safe(String value) {
        return value == null ? "N/A" : value;
    }

    private static GpuDevice gpu() {
        return RenderSystem.getDevice();
    }

    private static String gpuVendor() {
        DeviceInfo info = gpuInfo();
        return info != null ? info.vendorName() : "Unknown";
    }

    private static String gpuRenderer() {
        DeviceInfo info = gpuInfo();
        return info != null ? info.name() : "Unknown renderer";
    }

    private static String gpuBackend() {
        DeviceInfo info = gpuInfo();
        return info != null ? info.backendName() : "Unknown backend";
    }

    private static String gpuVersion() {
        DeviceInfo info = gpuInfo();
        return info != null ? info.driverInfo() : "";
    }

    private static DeviceInfo gpuInfo() {
        GpuDevice gpu = gpu();
        return gpu != null ? gpu.getDeviceInfo() : null;
    }
}
