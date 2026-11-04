package com.rinkynooble.lostcitiesdevtool.mixin;

import com.rinkynooble.lostcitiesdevtool.platform.Config;
import com.rinkynooble.lostcitiesdevtool.platform.LostCitiesDevTool;
import com.rinkynooble.lostcitiesdevtool.diagnostics.FaultReport;
import com.rinkynooble.lostcitiesdevtool.diagnostics.LastFault;
import mcjty.lostcities.worldgen.ErrorLogger;
import mcjty.lostcities.worldgen.IDimensionInfo;
import mcjty.lostcities.worldgen.LostCityFeature;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

/**
 * Features 1.2 and 1.3. Reports a caught generation fault with everything the mod
 * knows at that point.
 *
 * <p>{@code LostCityFeature} catches every fault raised during chunk generation and
 * logs {@code Error generating chunk <x>,<z>: <message>}. Three things make that
 * line hard to act on.
 *
 * <p>The coordinates are the chunk that was being generated, which is often not the
 * chunk at fault. A fault raised while building a chunk's {@code BuildingInfo}
 * spreads to every neighbour that queries it, and three broken buildings produced 77
 * failed chunks over a 13 by 10 chunk area on 7.4.12.
 *
 * <p>The palette message names the part, when the fault is in a palette that failed
 * to define or resolve the character.
 *
 * <p>The JVM stops recording stack traces for a repeatedly thrown exception, so in a
 * long run most lines carry only a message, or {@code null}.
 *
 * <p>Two calls in the catch block are redirected. Neither is suppressed: the stock
 * output is produced exactly as before, and a fuller report is added beside it, so a
 * log from a modded instance still contains what an unmodded one would.
 */
@Mixin(LostCityFeature.class)
public abstract class LostCityFeatureMixin {

    /**
     * Where the try/catch lives depends on the version: directly in {@code place} up to
     * 8.3.10 and 9.4.2, and from 8.4.0 and 9.5.0 in the lambda that the chunk locking
     * wrapper calls. Each version has one of the two, so both are named and the
     * injection still has to land once. The handlers are static because the lambda is.
     *
     * <p>A lambda's number is assigned by the compiler and is not part of any contract,
     * so {@code tools/check-neoforge-sweep.py} reads it from every jar.
     */
    private static final String PLACE_METHOD =
            "place(Lnet/minecraft/world/level/levelgen/feature/FeaturePlaceContext;)Z";
    private static final String PLACE_LAMBDA =
            "lambda$place$0(Lnet/minecraft/server/level/WorldGenRegion;"
                    + "Lmcjty/lostcities/worldgen/IDimensionInfo;)Z";

    /**
     * 8.0.0 to 8.1.1 log the message and never print the exception, so this is the
     * only place on those versions where the exception can be read. From 8.2.0 the
     * redirect below sees the same exception, which sets the same value.
     */
    @Redirect(
            method = {PLACE_METHOD, PLACE_LAMBDA},
            at = @At(value = "INVOKE",
                    target = "Ljava/lang/Exception;getMessage()Ljava/lang/String;"),
            require = 0)
    private static String lostcitiesdevtool$captureFaultFromMessage(Exception fault) {
        LastFault.set(fault);
        return fault.getMessage();
    }

    /**
     * The catch block prints the exception and then calls {@code logChunkInfo}, which
     * is not given it. Capture it here so the second redirect can report it.
     */
    @Redirect(
            method = {PLACE_METHOD, PLACE_LAMBDA},
            at = @At(value = "INVOKE",
                    target = "Ljava/lang/Exception;printStackTrace()V"),
            require = 0)
    private static void lostcitiesdevtool$captureFault(Exception fault) {
        LastFault.set(fault);
        fault.printStackTrace();
    }

    @Redirect(
            method = {PLACE_METHOD, PLACE_LAMBDA},
            at = @At(value = "INVOKE",
                    target = "Lmcjty/lostcities/worldgen/ErrorLogger;logChunkInfo("
                            + "IILmcjty/lostcities/worldgen/IDimensionInfo;)V"))
    private static void lostcitiesdevtool$report(int chunkX, int chunkZ, IDimensionInfo provider) {
        Throwable fault = LastFault.take();

        if (!Config.detailedFaultReports()) {
            ErrorLogger.logChunkInfo(chunkX, chunkZ, provider);
            return;
        }
        try {
            ErrorLogger.logChunkInfo(chunkX, chunkZ, provider);
        } catch (Exception ignored) {
            // logChunkInfo rebuilds this chunk's BuildingInfo, which is the call that
            // threw for a condition fault. The mod reports its own failure here and
            // carries on, and so does this.
        }
        try {
            FaultReport.log(chunkX, chunkZ, provider, fault);
        } catch (Exception e) {
            // A diagnostic must never become the fault.
            LostCitiesDevTool.LOGGER.error("DevTool fault report failed: {}", e.toString());
        }
    }
}
