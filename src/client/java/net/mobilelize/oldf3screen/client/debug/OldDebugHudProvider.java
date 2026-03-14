package net.mobilelize.oldf3screen.client.debug;

import com.google.common.collect.Lists;
import com.google.common.collect.Maps;
import com.mojang.blaze3d.platform.GLX;
import com.mojang.blaze3d.systems.GpuDevice;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.datafixers.DataFixUtils;
import it.unimi.dsi.fastutil.longs.LongSet;
import it.unimi.dsi.fastutil.longs.LongSets;
import it.unimi.dsi.fastutil.objects.Object2IntMap;
import net.fabricmc.api.EnvType;
import net.fabricmc.api.Environment;
import net.minecraft.SharedConstants;
import net.minecraft.block.BlockState;
import net.minecraft.client.ClientBrandRetriever;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.network.ClientPlayNetworkHandler;
import net.minecraft.entity.Entity;
import net.minecraft.entity.SpawnGroup;
import net.minecraft.fluid.FluidState;
import net.minecraft.network.ClientConnection;
import net.minecraft.registry.Registries;
import net.minecraft.registry.entry.RegistryEntry;
import net.minecraft.server.ServerTickManager;
import net.minecraft.server.integrated.IntegratedServer;
import net.minecraft.server.world.ServerChunkManager;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.state.property.Property;
import net.minecraft.util.Formatting;
import net.minecraft.util.Identifier;
import net.minecraft.util.Util;
import net.minecraft.util.hit.BlockHitResult;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.ChunkPos;
import net.minecraft.util.math.ChunkSectionPos;
import net.minecraft.util.math.Direction;
import net.minecraft.util.math.MathHelper;
import net.minecraft.world.Heightmap;
import net.minecraft.world.LightType;
import net.minecraft.world.LocalDifficulty;
import net.minecraft.world.SpawnHelper;
import net.minecraft.world.World;
import net.minecraft.world.biome.Biome;
import net.minecraft.world.biome.source.BiomeSource;
import net.minecraft.world.biome.source.util.MultiNoiseUtil;
import net.minecraft.world.chunk.WorldChunk;
import net.minecraft.world.gen.chunk.ChunkGenerator;
import net.minecraft.world.gen.noise.NoiseConfig;
import net.minecraft.world.tick.TickManager;
import org.jetbrains.annotations.Nullable;

import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * Contains the full classic F3 debug text generation logic.
 * All Minecraft data access goes through {@link DebugHudContext}.
 * Static helper methods mirror the private methods that were in the old DebugHud.
 *
 * MC API wrappers are grouped at the bottom. If Mojang renames or restructures
 * any of these, only the wrapper needs updating.
 */
@Environment(EnvType.CLIENT)
public final class OldDebugHudProvider {

    private static final Map<Heightmap.Type, String> HEIGHTMAP_NAMES = Maps.newEnumMap(Map.of(
            Heightmap.Type.WORLD_SURFACE_WG,          "SW",
            Heightmap.Type.WORLD_SURFACE,             "S",
            Heightmap.Type.OCEAN_FLOOR_WG,            "OW",
            Heightmap.Type.OCEAN_FLOOR,               "O",
            Heightmap.Type.MOTION_BLOCKING,           "M",
            Heightmap.Type.MOTION_BLOCKING_NO_LEAVES, "ML"
    ));

    private OldDebugHudProvider() {}

    // =========================================================================
    // Left panel
    // =========================================================================

    public static List<String> getLeftText(DebugHudContext ctx) {
        MinecraftClient client = ctx.client();
        IntegratedServer integratedServer = client.getServer();
        ClientPlayNetworkHandler networkHandler = client.getNetworkHandler();

        float packetsSent     = 0f;
        float packetsReceived = 0f;
        if (networkHandler != null) {
            ClientConnection connection = networkHandler.getConnection();
            packetsSent     = getAveragePacketsSent(connection);
            packetsReceived = getAveragePacketsReceived(connection);
        }

        TickManager tickManager = getWorld(client).getTickManager();
        String tickState;
        if (tickManager.isStepping()) {
            tickState = " (frozen - stepping)";
        } else if (tickManager.isFrozen()) {
            tickState = " (frozen)";
        } else {
            tickState = "";
        }

        String serverLine;
        if (integratedServer != null) {
            ServerTickManager stm = integratedServer.getTickManager();
            boolean sprinting = stm.isSprinting();
            if (sprinting) tickState = " (sprinting)";
            String mspt = sprinting ? "-" : String.format(Locale.ROOT, "%.1f", getMillisPerTick(tickManager));
            serverLine = String.format(Locale.ROOT,
                    "Integrated server @ %.1f/%s ms%s, %.0f tx, %.0f rx",
                    getServerAvgTickTime(integratedServer), mspt, tickState, packetsSent, packetsReceived);
        } else {
            String brand = networkHandler != null ? getNetworkBrand(networkHandler) : "N/A";
            serverLine = String.format(Locale.ROOT,
                    "\"%s\" server%s, %.0f tx, %.0f rx",
                    brand, tickState, packetsSent, packetsReceived);
        }

        BlockPos blockPos = client.getCameraEntity().getBlockPos();

        // ---- Reduced debug info path ----------------------------------------
        if (client.hasReducedDebugInfo()) {
            return Lists.newArrayList(
                    "Minecraft " + SharedConstants.getGameVersion().name()
                            + " (" + client.getGameVersion() + "/" + ClientBrandRetriever.getClientModName() + ")",
                    buildFpsString(client),
                    serverLine,
                    getChunksDebugString(client),
                    getEntitiesDebugString(client),
                    "P: " + getParticleDebugString(client) + ". T: " + client.world.getRegularEntityCount(),
                    client.world.asString(),
                    "",
                    String.format(Locale.ROOT, "Chunk-relative: %d %d %d",
                            blockPos.getX() & 15, blockPos.getY() & 15, blockPos.getZ() & 15)
            );
        }

        // ---- Full debug info path -------------------------------------------
        Entity entity = client.getCameraEntity();
        Direction direction = entity.getHorizontalFacing();
        String facingDesc = switch (direction) {
            case NORTH -> "Towards negative Z";
            case SOUTH -> "Towards positive Z";
            case WEST  -> "Towards negative X";
            case EAST  -> "Towards positive X";
            default    -> "Invalid";
        };

        ChunkPos chunkPos = ctx.chunkPos();
        World world = getWorld(client);
        LongSet forcedChunks = world instanceof ServerWorld sw ? sw.getForcedChunks() : LongSets.EMPTY_SET;

        List<String> list = Lists.newArrayList(
                "Minecraft " + SharedConstants.getGameVersion().name()
                        + " (" + client.getGameVersion() + "/" + ClientBrandRetriever.getClientModName()
                        + ("release".equalsIgnoreCase(client.getVersionType()) ? "" : "/" + client.getVersionType()) + ")",
                buildFpsString(client),
                serverLine,
                getChunksDebugString(client),
                getEntitiesDebugString(client),
                "P: " + getParticleDebugString(client) + ". T: " + client.world.getRegularEntityCount(),
                client.world.asString()
        );

        String serverWorldStr = getServerWorldDebugString(client);
        if (serverWorldStr != null) list.add(serverWorldStr);

        list.add(client.world.getRegistryKey().getValue() + " FC: " + forcedChunks.size());
        list.add("");
        list.add(String.format(Locale.ROOT, "XYZ: %.3f / %.5f / %.3f",
                entity.getX(), entity.getY(), entity.getZ()));
        list.add(String.format(Locale.ROOT, "Block: %d %d %d [%d %d %d]",
                blockPos.getX(), blockPos.getY(), blockPos.getZ(),
                blockPos.getX() & 15, blockPos.getY() & 15, blockPos.getZ() & 15));
        list.add(String.format(Locale.ROOT, "Chunk: %d %d %d [%d %d in r.%d.%d.mca]",
                chunkPos.x, ChunkSectionPos.getSectionCoord(blockPos.getY()), chunkPos.z,
                chunkPos.getRegionRelativeX(), chunkPos.getRegionRelativeZ(),
                chunkPos.getRegionX(), chunkPos.getRegionZ()));
        list.add(String.format(Locale.ROOT, "Facing: %s (%s) (%.1f / %.1f)",
                direction, facingDesc,
                MathHelper.wrapDegrees(entity.getYaw()), MathHelper.wrapDegrees(entity.getPitch())));

        WorldChunk clientChunk = ctx.clientChunk();
        if (clientChunk == null || clientChunk.isEmpty()) {
            list.add("Waiting for chunk...");
        } else {
            int combinedLight = client.world.getChunkManager().getLightingProvider().getLight(blockPos, 0);
            int skyLight      = client.world.getLightLevel(LightType.SKY,   blockPos);
            int blockLight    = client.world.getLightLevel(LightType.BLOCK, blockPos);
            list.add("Client Light: " + combinedLight + " (" + skyLight + " sky, " + blockLight + " block)");

            WorldChunk serverChunk = ctx.serverChunk();

            StringBuilder sb = new StringBuilder("CH");
            for (Heightmap.Type t : Heightmap.Type.values()) {
                if (t.shouldSendToClient()) {
                    sb.append(" ").append(HEIGHTMAP_NAMES.get(t))
                      .append(": ").append(clientChunk.sampleHeightmap(t, blockPos.getX(), blockPos.getZ()));
                }
            }
            list.add(sb.toString());

            sb.setLength(0);
            sb.append("SH");
            for (Heightmap.Type t : Heightmap.Type.values()) {
                if (t.isStoredServerSide()) {
                    sb.append(" ").append(HEIGHTMAP_NAMES.get(t)).append(": ");
                    if (serverChunk != null) {
                        sb.append(serverChunk.sampleHeightmap(t, blockPos.getX(), blockPos.getZ()));
                    } else {
                        sb.append("??");
                    }
                }
            }
            list.add(sb.toString());

            if (client.world.isInHeightLimit(blockPos.getY())) {
                RegistryEntry<Biome> biome = client.world.getBiome(blockPos);
                list.add("Biome: " + getBiomeString(biome));
                if (serverChunk != null) {
                    float moonSize = world instanceof ServerWorld sw2 ? sw2.getMoonSize(blockPos) : 0.0f;
                    long inhabitedTime = serverChunk.getInhabitedTime();
                    LocalDifficulty ld = new LocalDifficulty(
                            world.getDifficulty(), world.getTimeOfDay(), inhabitedTime, moonSize);
                    list.add(String.format(Locale.ROOT, "Local Difficulty: %.2f // %.2f (Day %d)",
                            ld.getLocalDifficulty(), ld.getClampedLocalDifficulty(),
                            client.world.getTimeOfDay() / 24000L));
                } else {
                    list.add("Local Difficulty: ??");
                }
            }

            if (serverChunk != null && serverChunk.usesOldNoise()) {
                list.add("Blending: Old");
            }
        }

        ServerWorld serverWorld = getServerWorld(client);
        if (serverWorld != null) {
            ServerChunkManager scm  = serverWorld.getChunkManager();
            ChunkGenerator     gen  = scm.getChunkGenerator();
            NoiseConfig        nc   = scm.getNoiseConfig();
            gen.appendDebugHudText(list, nc, blockPos);
            MultiNoiseUtil.MultiNoiseSampler sampler = nc.getMultiNoiseSampler();
            BiomeSource biomeSource = gen.getBiomeSource();
            biomeSource.addDebugInfo(list, blockPos, sampler);
            SpawnHelper.Info spawnInfo = scm.getSpawnInfo();
            if (spawnInfo != null) {
                Object2IntMap<SpawnGroup> counts = spawnInfo.getGroupToCount();
                list.add("SC: " + spawnInfo.getSpawningChunkCount() + ", "
                        + Stream.of(SpawnGroup.values())
                               .map(g -> Character.toUpperCase(g.getName().charAt(0)) + ": " + counts.getInt(g))
                               .collect(Collectors.joining(", ")));
            } else {
                list.add("SC: N/A");
            }
        }

        Identifier postId = getPostProcessorId(client);
        if (postId != null) list.add("Post: " + postId);

        list.add(getSoundDebugString(client)
                + String.format(Locale.ROOT, " (Mood %d%%)",
                        Math.round(getMoodPercentage(client) * 100.0F)));

        return list;
    }

    // =========================================================================
    // Right panel
    // =========================================================================

    public static List<String> getRightText(DebugHudContext ctx) {
        MinecraftClient client = ctx.client();
        long maxMem   = Runtime.getRuntime().maxMemory();
        long totalMem = Runtime.getRuntime().totalMemory();
        long freeMem  = Runtime.getRuntime().freeMemory();
        long usedMem  = totalMem - freeMem;

        GpuDevice gpu = RenderSystem.getDevice();

        List<String> list = Lists.newArrayList(
                String.format(Locale.ROOT, "Java: %s", System.getProperty("java.version")),
                String.format(Locale.ROOT, "Mem: %2d%% %03d/%03dMB",
                        usedMem * 100L / maxMem, toMiB(usedMem), toMiB(maxMem)),
                String.format(Locale.ROOT, "Allocation rate: %03dMB/s",
                        toMiB(ctx.allocationRate())),
                String.format(Locale.ROOT, "Allocated: %2d%% %03dMB",
                        totalMem * 100L / maxMem, toMiB(totalMem)),
                "",
                String.format(Locale.ROOT, "CPU: %s", getCpuInfo()),
                "",
                String.format(Locale.ROOT, "Display: %dx%d (%s)",
                        client.getWindow().getFramebufferWidth(),
                        client.getWindow().getFramebufferHeight(),
                        getGpuVendor(gpu)),
                getGpuRenderer(gpu),
                String.format(Locale.ROOT, "%s %s", getGpuBackend(gpu), getGpuVersion(gpu))
        );

        if (client.hasReducedDebugInfo()) return list;

        if (ctx.blockHit().getType() == net.minecraft.util.hit.HitResult.Type.BLOCK) {
            BlockPos bp         = ((BlockHitResult) ctx.blockHit()).getBlockPos();
            BlockState bs       = client.world.getBlockState(bp);
            list.add("");
            list.add(Formatting.UNDERLINE + "Targeted Block: " + bp.getX() + ", " + bp.getY() + ", " + bp.getZ());
            list.add(String.valueOf(Registries.BLOCK.getId(bs.getBlock())));
            bs.getEntries().entrySet().forEach(e -> list.add(propertyToString(e)));
            bs.streamTags().map(t -> "#" + t.id()).forEach(list::add);
        }

        if (ctx.fluidHit().getType() == net.minecraft.util.hit.HitResult.Type.BLOCK) {
            BlockPos fp    = ((BlockHitResult) ctx.fluidHit()).getBlockPos();
            FluidState fs  = client.world.getFluidState(fp);
            list.add("");
            list.add(Formatting.UNDERLINE + "Targeted Fluid: " + fp.getX() + ", " + fp.getY() + ", " + fp.getZ());
            list.add(String.valueOf(Registries.FLUID.getId(fs.getFluid())));
            fs.getEntries().entrySet().forEach(e -> list.add(propertyToString(e)));
            fs.streamTags().map(t -> "#" + t.id()).forEach(list::add);
        }

        Entity targeted = client.targetedEntity;
        if (targeted != null) {
            list.add("");
            list.add(Formatting.UNDERLINE + "Targeted Entity");
            list.add(String.valueOf(Registries.ENTITY_TYPE.getId(targeted.getType())));
        }

        return list;
    }

    // =========================================================================
    // Private helpers (mirrors of old DebugHud private methods)
    // =========================================================================

    @Nullable
    private static ServerWorld getServerWorld(MinecraftClient client) {
        IntegratedServer server = client.getServer();
        return server != null ? server.getWorld(client.world.getRegistryKey()) : null;
    }

    @Nullable
    private static String getServerWorldDebugString(MinecraftClient client) {
        ServerWorld sw = getServerWorld(client);
        return sw != null ? sw.asString() : null;
    }

    private static World getWorld(MinecraftClient client) {
        return DataFixUtils.orElse(
                Optional.ofNullable(client.getServer())
                        .flatMap(s -> Optional.ofNullable(s.getWorld(client.world.getRegistryKey()))),
                client.world);
    }

    private static String buildFpsString(MinecraftClient client) {
        int fps       = getFps(client);
        int maxFps    = getMaxFps(client);
        boolean vsync = isVsync(client);
        String graphics     = getGraphicsMode(client);
        int biomeBlend      = getBiomeBlendRadius(client);

        StringBuilder sb = new StringBuilder();
        sb.append(fps).append(" fps");
        sb.append(" T: ").append(maxFps > 0 && maxFps < 260 ? maxFps : "inf");
        if (vsync) sb.append(" vsync");
        sb.append(" ").append(graphics);
        sb.append(" B: ").append(biomeBlend);
        return sb.toString();
    }

    private static String getBiomeString(RegistryEntry<Biome> biome) {
        return biome.getKeyOrValue().map(
                k -> k.getValue().toString(),
                b -> "[unregistered " + b + "]"
        );
    }

    private static String propertyToString(Map.Entry<Property<?>, Comparable<?>> entry) {
        Property<?> prop  = entry.getKey();
        Comparable<?> val = entry.getValue();
        String s = Util.getValueAsString(prop, val);
        if (Boolean.TRUE.equals(val))  s = Formatting.GREEN + s;
        else if (Boolean.FALSE.equals(val)) s = Formatting.RED + s;
        return prop.getName() + ": " + s;
    }

    private static long toMiB(long bytes) {
        return bytes / 1024L / 1024L;
    }

    // =========================================================================
    // MC API wrappers — update here if Mojang renames/restructures these
    // =========================================================================

    // -- FPS / render options -------------------------------------------------
    private static int getFps(MinecraftClient client) {
        return client.getCurrentFps();
    }

    private static int getMaxFps(MinecraftClient client) {
        return client.options.getMaxFps().getValue();
    }

    private static boolean isVsync(MinecraftClient client) {
        return client.options.getEnableVsync().getValue();
    }

    private static String getGraphicsMode(MinecraftClient client) {
        return client.options.getPreset().getValue().toString();
    }

    private static int getBiomeBlendRadius(MinecraftClient client) {
        return client.options.getBiomeBlendRadius().getValue();
    }

    // -- World renderer / managers --------------------------------------------
    private static String getChunksDebugString(MinecraftClient client) {
        return client.worldRenderer.getChunksDebugString();
    }

    private static String getEntitiesDebugString(MinecraftClient client) {
        return client.worldRenderer.getEntitiesDebugString();
    }

    private static String getParticleDebugString(MinecraftClient client) {
        return client.particleManager.getDebugString();
    }

    private static String getSoundDebugString(MinecraftClient client) {
        return client.getSoundManager().getDebugString();
    }

    private static float getMoodPercentage(MinecraftClient client) {
        return client.player.getMoodPercentage();
    }

    @Nullable
    private static Identifier getPostProcessorId(MinecraftClient client) {
        return client.gameRenderer.getPostProcessorId();
    }

    // -- Network / tick timing ------------------------------------------------
    private static float getAveragePacketsSent(ClientConnection connection) {
        return connection.getAveragePacketsSent();
    }

    private static float getAveragePacketsReceived(ClientConnection connection) {
        return connection.getAveragePacketsReceived();
    }

    private static String getNetworkBrand(ClientPlayNetworkHandler handler) {
        return handler.getBrand();
    }

    private static float getMillisPerTick(TickManager tickManager) {
        return tickManager.getMillisPerTick();
    }

    private static float getServerAvgTickTime(IntegratedServer server) {
        return server.getAverageTickTime();
    }

    // -- GPU / hardware -------------------------------------------------------
    private static String getCpuInfo() {
        return GLX._getCpuInfo();
    }

    private static String getGpuVendor(GpuDevice gpu) {
        return gpu.getVendor();
    }

    private static String getGpuRenderer(GpuDevice gpu) {
        return gpu.getRenderer();
    }

    private static String getGpuBackend(GpuDevice gpu) {
        return gpu.getBackendName();
    }

    private static String getGpuVersion(GpuDevice gpu) {
        return gpu.getVersion();
    }
}
