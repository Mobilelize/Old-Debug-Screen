package net.mobilelize.oldf3screen.mixin.client;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.DebugScreenOverlay;
import net.minecraft.client.gui.components.debugchart.BandwidthDebugChart;
import net.minecraft.client.gui.components.debugchart.FpsDebugChart;
import net.minecraft.client.gui.components.debugchart.PingDebugChart;
import net.minecraft.client.gui.components.debugchart.ProfilerPieChart;
import net.minecraft.client.gui.components.debugchart.TpsDebugChart;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.phys.HitResult;
import net.mobilelize.oldf3screen.client.debug.AllocationRateCalculator;
import net.mobilelize.oldf3screen.client.debug.DebugHudContext;
import net.mobilelize.oldf3screen.client.debug.OldDebugHudProvider;
import org.jetbrains.annotations.Nullable;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.List;
import java.util.Objects;

@Mixin(value = DebugScreenOverlay.class, remap = false)
public abstract class DebugHudMixin {

    @Shadow @Final private Minecraft minecraft;
    @Shadow @Final private Font font;
    @Shadow private ChunkPos lastPos;
    @Shadow private LevelChunk clientChunk;
    @Shadow private boolean renderProfilerChart;
    @Shadow private boolean renderFpsCharts;
    @Shadow private boolean renderNetworkCharts;
    @Shadow @Final private FpsDebugChart fpsChart;
    @Shadow @Final private TpsDebugChart tpsChart;
    @Shadow @Final private PingDebugChart pingChart;
    @Shadow @Final private BandwidthDebugChart bandwidthChart;
    @Shadow @Final private ProfilerPieChart profilerPieChart;

    @Shadow public abstract void clearChunkCache();

    @Unique
    private final AllocationRateCalculator oldf3screen$allocCalc = new AllocationRateCalculator();

    @Inject(method = "extractRenderState", at = @At("HEAD"), cancellable = true, remap = false)
    private void oldf3screen$extractRenderState(GuiGraphicsExtractor graphics, CallbackInfo ci) {
        if (!minecraft.isGameLoadFinished()) return;
        if (minecraft.gui.hud.isHidden() && minecraft.gui.screen() == null) return;

        boolean showF3 = minecraft.debugEntries.isOverlayVisible();
        boolean showCharts = renderProfilerChart || renderFpsCharts || renderNetworkCharts;

        if (!showF3 && !showCharts) return;

        ci.cancel();
        graphics.nextStratum();

        if (showF3 && minecraft.getCameraEntity() != null && minecraft.level != null) {
            oldf3screen$extractDebugText(graphics);
        }

        if (showCharts) {
            graphics.nextStratum();
            oldf3screen$extractCharts(graphics);
        }
    }

    @Unique
    private void oldf3screen$extractDebugText(GuiGraphicsExtractor graphics) {
        Entity entity = minecraft.getCameraEntity();
        BlockPos blockPos = entity.blockPosition();
        ChunkPos chunkPos = ChunkPos.containing(blockPos);
        if (!Objects.equals(lastPos, chunkPos)) {
            lastPos = chunkPos;
            clearChunkCache();
        }

        HitResult blockHit = entity.pick(20.0, 0.0F, false);
        HitResult fluidHit = entity.pick(20.0, 0.0F, true);

        long totalMem = Runtime.getRuntime().totalMemory();
        long freeMem = Runtime.getRuntime().freeMemory();
        long allocRate = oldf3screen$allocCalc.get(totalMem - freeMem);

        LevelChunk currentClientChunk = oldf3screen$getClientChunk(chunkPos);
        DebugHudContext ctx = new DebugHudContext(
                minecraft, blockHit, fluidHit, chunkPos, currentClientChunk, null, allocRate);

        List<String> leftText = OldDebugHudProvider.getLeftText(ctx);
        List<String> rightText = OldDebugHudProvider.getRightText(ctx);

        leftText.add("");
        boolean hasServer = minecraft.getSingleplayerServer() != null;
        leftText.add("Debug charts: [F3+1] Profiler " + (renderProfilerChart ? "visible" : "hidden")
                + "; [F3+2] " + (hasServer ? "FPS + TPS " : "FPS ")
                + (renderFpsCharts ? "visible" : "hidden")
                + "; [F3+3] " + (!minecraft.isLocalServer() ? "Bandwidth + Ping" : "Ping")
                + (renderNetworkCharts ? " visible" : " hidden"));
        leftText.add("For help: press F3 + Q");

        oldf3screen$drawText(graphics, leftText, true);
        oldf3screen$drawText(graphics, rightText, false);
    }

    @Nullable
    @Unique
    private LevelChunk oldf3screen$getClientChunk(ChunkPos chunkPos) {
        if (minecraft.level == null) return null;
        if (clientChunk == null || !Objects.equals(clientChunk.getPos(), chunkPos)) {
            clientChunk = minecraft.level.getChunk(chunkPos.x(), chunkPos.z());
        }
        return clientChunk;
    }

    @Unique
    private void oldf3screen$drawText(GuiGraphicsExtractor graphics, List<String> lines, boolean left) {
        int y = 2;
        int lineHeight = font.lineHeight;
        for (String line : lines) {
            if (line == null) continue;
            if (line.isEmpty()) {
                y += lineHeight;
                continue;
            }

            int width = font.width(line);
            int x = left ? 2 : graphics.guiWidth() - width - 2;
            graphics.fill(x - 1, y - 1, x + width + 1, y + lineHeight - 1, 0x90505050);
            graphics.text(font, line, x, y, 0xFFE0E0E0, false);
            y += lineHeight;
        }
    }

    @Unique
    private void oldf3screen$extractCharts(GuiGraphicsExtractor graphics) {
        profilerPieChart.setBottomOffset(10);

        if (renderFpsCharts) {
            int w = graphics.guiWidth();
            int half = w / 2;
            int fpsWidth = fpsChart.getWidth(half);
            fpsChart.extractRenderState(graphics, 0, fpsWidth);

            int tpsWidth = tpsChart.getWidth(half);
            tpsChart.extractRenderState(graphics, w - tpsWidth, tpsWidth);
            profilerPieChart.setBottomOffset(tpsChart.getFullHeight());
        }

        if (renderNetworkCharts && minecraft.getConnection() != null) {
            int w = graphics.guiWidth();
            int half = w / 2;
            if (!minecraft.isLocalServer()) {
                int bandwidthWidth = bandwidthChart.getWidth(half);
                bandwidthChart.extractRenderState(graphics, 0, bandwidthWidth);
            }
            int pingWidth = pingChart.getWidth(half);
            pingChart.extractRenderState(graphics, w - pingWidth, pingWidth);
            profilerPieChart.setBottomOffset(pingChart.getFullHeight());
        }

        if (renderProfilerChart) {
            profilerPieChart.extractRenderState(graphics);
        }
    }
}
