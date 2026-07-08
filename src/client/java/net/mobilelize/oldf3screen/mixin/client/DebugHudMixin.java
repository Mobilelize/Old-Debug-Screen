package net.mobilelize.oldf3screen.mixin.client;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.DebugScreenOverlay;
import net.minecraft.client.gui.components.debugchart.BandwidthDebugChart;
import net.minecraft.client.gui.components.debugchart.FpsDebugChart;
import net.minecraft.client.gui.components.debugchart.PingDebugChart;
import net.minecraft.client.gui.components.debugchart.ProfilerPieChart;
import net.minecraft.client.gui.components.debugchart.TpsDebugChart;
import net.minecraft.client.server.IntegratedServer;
import net.minecraft.core.BlockPos;
import net.minecraft.util.debugchart.LocalSampleLogger;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import net.minecraft.world.phys.HitResult;
import net.mobilelize.oldf3screen.client.debug.AllocationRateCalculator;
import net.mobilelize.oldf3screen.client.debug.DebugHudContext;
import net.mobilelize.oldf3screen.client.debug.OldDebugHudProvider;
import org.jetbrains.annotations.Nullable;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.gen.Invoker;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.List;
import java.util.Objects;

@Mixin(DebugScreenOverlay.class)
public abstract class DebugHudMixin {

    // TODO: verify field name is "minecraft" in DebugScreenOverlay (check mcsrc.dev)
    @Shadow @Final private Minecraft minecraft;

    // Mapped from Yarn: pos → lastPos
    @Shadow @Nullable private ChunkPos lastPos;
    // Mapped from Yarn: resetChunk() → clearChunkCache()
    @Shadow public abstract void clearChunkCache();

    // Mapped from Yarn boolean field names
    @Shadow private boolean renderProfilerChart;
    @Shadow private boolean renderFpsCharts;
    @Shadow private boolean renderNetworkCharts;

    // TODO: verify these field names in DebugScreenOverlay — check mcsrc.dev
    @Shadow @Final private FpsDebugChart fpsChart;
    @Shadow @Final private TpsDebugChart tpsChart;
    @Shadow @Final private PingDebugChart pingChart;
    @Shadow @Final private BandwidthDebugChart bandwidthChart;
    @Shadow @Final private ProfilerPieChart profilerPieChart;

    // Mapped from Yarn: tickNanosLog → tickTimeLogger
    @Shadow @Final private LocalSampleLogger tickTimeLogger;

    // Mapped from Yarn: shouldRenderTickCharts() → showFpsCharts()
    @Shadow public abstract boolean showFpsCharts();
    // Mapped from Yarn: shouldShowPacketSizeAndPingCharts() → showNetworkCharts()
    @Shadow public abstract boolean showNetworkCharts();

    // extractLines is private in 26.1 — @Invoker instead of @Shadow
    // TODO: verify method name "extractLines" on DebugScreenOverlay (mcsrc.dev)
    @Invoker("extractLines")
    abstract void oldf3screen$invokeExtractLines(GuiGraphicsExtractor graphics, List<String> lines, boolean alignLeft);

    @Unique
    private final AllocationRateCalculator oldf3screen$allocCalc = new AllocationRateCalculator();

    // TODO: if "extractRenderState" doesn't exist, try "render" — verify on mcsrc.dev
    @Inject(method = "extractRenderState", at = @At("HEAD"), cancellable = true)
    private void oldf3screen$render(GuiGraphicsExtractor graphics, CallbackInfo ci) {
        ci.cancel();

        if (!minecraft.isGameLoadFinished()) return;
        if (minecraft.options.hideGui && minecraft.screen == null) return;

        boolean showF3     = minecraft.debugEntries.isOverlayVisible();
        boolean showCharts = renderProfilerChart || showFpsCharts() || showNetworkCharts();

        if (!showF3 && !showCharts) return;

        if (showF3 && minecraft.getCameraEntity() != null && minecraft.level != null) {
            oldf3screen$renderDebugText(graphics);
        }

        if (showCharts) {
            graphics.nextStratum();
            oldf3screen$renderCharts(graphics);
        }
    }

    @Unique
    private void oldf3screen$renderDebugText(GuiGraphicsExtractor graphics) {
        var entity = minecraft.getCameraEntity();

        if (!minecraft.showOnlyReducedInfo()) {
            BlockPos blockPos = entity.blockPosition();
            ChunkPos chunkPos = new ChunkPos(blockPos.getX(), blockPos.getZ());
            if (!Objects.equals(this.lastPos, chunkPos)) {
                this.lastPos = chunkPos;
                clearChunkCache();
            }
        }

        HitResult blockHit = entity.pick(20.0, 0.0F, false);
        HitResult fluidHit = entity.pick(20.0, 0.0F, true);

        long totalMem  = Runtime.getRuntime().totalMemory();
        long freeMem   = Runtime.getRuntime().freeMemory();
        long allocRate = oldf3screen$allocCalc.get(totalMem - freeMem);

        LevelChunk clientChunk = null;
        LevelChunk serverChunk = null;
        if (!minecraft.showOnlyReducedInfo() && this.lastPos != null) {
            clientChunk = minecraft.level.getChunk(this.lastPos.x(), this.lastPos.z());
            IntegratedServer server = minecraft.getSingleplayerServer();
            if (server != null) {
                var sw = server.getLevel(minecraft.level.dimension());
                if (sw != null) {
                    ChunkAccess c = sw.getChunk(this.lastPos.x(), this.lastPos.z(), ChunkStatus.FULL, false);
                    if (c instanceof LevelChunk wc) serverChunk = wc;
                }
            }
        }

        DebugHudContext ctx = new DebugHudContext(
                minecraft, blockHit, fluidHit,
                this.lastPos,
                clientChunk,
                serverChunk,
                allocRate);

        List<String> leftText  = OldDebugHudProvider.getLeftText(ctx);
        List<String> rightText = OldDebugHudProvider.getRightText(ctx);

        leftText.add("");
        boolean hasServer = minecraft.getSingleplayerServer() != null;
        leftText.add("Debug charts: [F3+1] Profiler " + (renderProfilerChart ? "visible" : "hidden")
                + "; [F3+2] " + (hasServer ? "FPS + TPS " : "FPS ")
                + (renderFpsCharts ? "visible" : "hidden")
                + "; [F3+3] " + (!minecraft.isLocalServer() ? "Bandwidth + Ping" : "Ping")
                + (renderNetworkCharts ? " visible" : " hidden"));
        leftText.add("For help: press F3 + Q");

        oldf3screen$invokeExtractLines(graphics, leftText,  true);
        oldf3screen$invokeExtractLines(graphics, rightText, false);
    }

    @Unique
    private void oldf3screen$renderCharts(GuiGraphicsExtractor graphics) {
        profilerPieChart.setBottomOffset(10);

        if (showFpsCharts()) {
            int w    = graphics.guiWidth();
            int half = w / 2;
            fpsChart.extractRenderState(graphics, 0, fpsChart.getWidth(half));
            if (tickTimeLogger.size() > 0) {
                int tw = tpsChart.getWidth(half);
                tpsChart.extractRenderState(graphics, w - tw, tw);
            }
            profilerPieChart.setBottomOffset(tpsChart.getFullHeight());
        }

        if (showNetworkCharts() && minecraft.getConnection() != null) {
            int w    = graphics.guiWidth();
            int half = w / 2;
            if (!minecraft.isLocalServer()) {
                bandwidthChart.extractRenderState(graphics, 0, bandwidthChart.getWidth(half));
            }
            int pw = pingChart.getWidth(half);
            pingChart.extractRenderState(graphics, w - pw, pw);
            profilerPieChart.setBottomOffset(pingChart.getFullHeight());
        }

        profilerPieChart.extractRenderState(graphics);
    }
}
