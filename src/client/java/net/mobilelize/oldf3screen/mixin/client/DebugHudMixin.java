package net.mobilelize.oldf3screen.mixin.client;

import net.minecraft.client.MinecraftClient;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.hud.DebugHud;
import net.minecraft.client.gui.hud.debug.chart.PacketSizeChart;
import net.minecraft.client.gui.hud.debug.chart.PieChart;
import net.minecraft.client.gui.hud.debug.chart.PingChart;
import net.minecraft.client.gui.hud.debug.chart.RenderingChart;
import net.minecraft.client.gui.hud.debug.chart.TickChart;
import net.minecraft.entity.Entity;
import net.minecraft.server.integrated.IntegratedServer;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.util.hit.HitResult;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.ChunkPos;
import net.minecraft.util.profiler.MultiValueDebugSampleLogImpl;
import net.minecraft.world.chunk.ChunkStatus;
import net.minecraft.world.chunk.WorldChunk;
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

@Mixin(DebugHud.class)
public abstract class DebugHudMixin {

    @Shadow @Final private MinecraftClient client;

    @Shadow @Nullable private ChunkPos pos;
    @Shadow public abstract void resetChunk();

    @Shadow private boolean renderingChartVisible;
    @Shadow private boolean renderingAndTickChartsVisible;
    @Shadow private boolean packetSizeAndPingChartsVisible;

    @Shadow @Final private RenderingChart renderingChart;
    @Shadow @Final private TickChart tickChart;
    @Shadow @Final private PingChart pingChart;
    @Shadow @Final private PacketSizeChart packetSizeChart;
    @Shadow @Final private PieChart pieChart;
    @Shadow @Final private MultiValueDebugSampleLogImpl tickNanosLog;

    @Shadow public abstract boolean shouldRenderTickCharts();
    @Shadow public abstract boolean shouldShowPacketSizeAndPingCharts();
    @Shadow protected abstract void drawText(DrawContext context, List<String> lines, boolean left);

    @Unique
    private final AllocationRateCalculator oldf3screen$allocCalc = new AllocationRateCalculator();

    @Inject(method = "render", at = @At("HEAD"), cancellable = true)
    private void oldf3screen$render(DrawContext context, CallbackInfo ci) {
        ci.cancel();

        if (!client.isFinishedLoading()) return;
        if (client.options.hudHidden && client.currentScreen == null) return;

        boolean showF3     = client.debugHudEntryList.isF3Enabled();
        boolean showCharts = renderingChartVisible || shouldRenderTickCharts() || shouldShowPacketSizeAndPingCharts();

        if (!showF3 && !showCharts) return;

        if (showF3 && client.getCameraEntity() != null && client.world != null) {
            oldf3screen$renderDebugText(context);
        }

        if (showCharts) {
            context.createNewRootLayer();
            oldf3screen$renderCharts(context);
        }
    }

    @Unique
    private void oldf3screen$renderDebugText(DrawContext context) {
        Entity entity = client.getCameraEntity();

        if (!client.hasReducedDebugInfo()) {
            BlockPos blockPos = entity.getBlockPos();
            ChunkPos chunkPos = new ChunkPos(blockPos);
            if (!Objects.equals(this.pos, chunkPos)) {
                this.pos = chunkPos;
                resetChunk();
            }
        }

        HitResult blockHit = entity.raycast(20.0, 0.0F, false);
        HitResult fluidHit = entity.raycast(20.0, 0.0F, true);

        long totalMem = Runtime.getRuntime().totalMemory();
        long freeMem  = Runtime.getRuntime().freeMemory();
        long allocRate = oldf3screen$allocCalc.get(totalMem - freeMem);

        WorldChunk clientChunk = null;
        WorldChunk serverChunk = null;
        if (!client.hasReducedDebugInfo() && this.pos != null) {
            clientChunk = client.world.getChunk(this.pos.x, this.pos.z);
            IntegratedServer server = client.getServer();
            if (server != null) {
                ServerWorld sw = server.getWorld(client.world.getRegistryKey());
                if (sw != null) {
                    net.minecraft.world.chunk.Chunk c = sw.getChunk(this.pos.x, this.pos.z, ChunkStatus.FULL, false);
                    if (c instanceof WorldChunk wc) serverChunk = wc;
                }
            }
        }

        DebugHudContext ctx = new DebugHudContext(
                client, blockHit, fluidHit,
                this.pos,
                clientChunk,
                serverChunk,
                allocRate);

        List<String> leftText  = OldDebugHudProvider.getLeftText(ctx);
        List<String> rightText = OldDebugHudProvider.getRightText(ctx);

        leftText.add("");
        boolean hasServer = client.getServer() != null;
        leftText.add("Debug charts: [F3+1] Profiler " + (renderingChartVisible ? "visible" : "hidden")
                + "; [F3+2] " + (hasServer ? "FPS + TPS " : "FPS ")
                + (renderingAndTickChartsVisible ? "visible" : "hidden")
                + "; [F3+3] " + (!client.isInSingleplayer() ? "Bandwidth + Ping" : "Ping")
                + (packetSizeAndPingChartsVisible ? " visible" : " hidden"));
        leftText.add("For help: press F3 + Q");

        drawText(context, leftText,  true);
        drawText(context, rightText, false);
    }


    @Unique
    private void oldf3screen$renderCharts(DrawContext context) {
        pieChart.setBottomMargin(10);

        if (shouldRenderTickCharts()) {
            int w    = context.getScaledWindowWidth();
            int half = w / 2;
            renderingChart.render(context, 0, renderingChart.getWidth(half));
            if (tickNanosLog.getLength() > 0) {
                int tw = tickChart.getWidth(half);
                tickChart.render(context, w - tw, tw);
            }
            pieChart.setBottomMargin(tickChart.getHeight());
        }

        if (shouldShowPacketSizeAndPingCharts() && client.getNetworkHandler() != null) {
            int w    = context.getScaledWindowWidth();
            int half = w / 2;
            if (!client.isInSingleplayer()) {
                packetSizeChart.render(context, 0, packetSizeChart.getWidth(half));
            }
            int pw = pingChart.getWidth(half);
            pingChart.render(context, w - pw, pw);
            pieChart.setBottomMargin(pingChart.getHeight());
        }

        pieChart.render(context);
    }
}
