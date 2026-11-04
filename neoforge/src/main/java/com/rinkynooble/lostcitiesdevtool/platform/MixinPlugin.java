package com.rinkynooble.lostcitiesdevtool.platform;

import org.objectweb.asm.Opcodes;
import org.objectweb.asm.tree.AbstractInsnNode;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.MethodInsnNode;
import org.objectweb.asm.tree.MethodNode;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.spongepowered.asm.mixin.extensibility.IMixinConfigPlugin;
import org.spongepowered.asm.mixin.extensibility.IMixinInfo;
import org.spongepowered.asm.service.MixinService;

import java.util.List;
import java.util.Set;

/**
 * Skips a repair on a Lost Cities version that does not have the code it repairs.
 *
 * <p>Each jar spans a Lost Cities line whose oldest versions predate some of the code
 * this mod patches. A repair for a bug that version does not have is not a failure,
 * so its mixin is skipped and the log says which setting does nothing here. Every
 * other mixin stays required, so a target that moved still stops the game at boot.
 *
 * <p>The target class is asked what it contains rather than comparing version
 * numbers. A number says what the code should be; the class says what it is.
 */
public final class MixinPlugin implements IMixinConfigPlugin {

    private static final Logger LOGGER = LoggerFactory.getLogger("lostcities_devtool");

    private static final String BUILDING_INFO_INIT =
            "(Lmcjty/lostcities/varia/ChunkCoord;Lmcjty/lostcities/worldgen/IDimensionInfo;)V";
    private static final String GENERATE_STREET =
            "(Lmcjty/lostcities/worldgen/lost/BuildingInfo;Lmcjty/lostcities/worldgen/ChunkHeightmap;)V";

    @Override
    public boolean shouldApplyMixin(String targetClassName, String mixinClassName) {
        String mixin = mixinClassName.substring(mixinClassName.lastIndexOf('.') + 1);
        return switch (mixin) {
            case "ConditionContextMixin", "ConditionContextAccessor" -> applies(
                    targetClassName, mixin, "fixBelowPart", "belowPart field",
                    node -> node.fields.stream().anyMatch(f -> f.name.equals("belowPart")));
            case "BuildingInfoStreetMixin" -> applies(
                    targetClassName, mixin, "fixFullStreetShape", "bounded street roll",
                    node -> rollsBounded(node, "<init>", BUILDING_INFO_INIT));
            case "LostCityTerrainFeatureMixin" -> applies(
                    targetClassName, mixin, "fixFullStreetShape", "bounded street roll",
                    node -> rollsBounded(node, "generateStreet", GENERATE_STREET));
            default -> true;
        };
    }

    private interface Shape {
        boolean in(ClassNode node);
    }

    private static boolean applies(String target, String mixin, String setting, String wanted,
                                   Shape shape) {
        ClassNode node;
        try {
            node = MixinService.getService().getBytecodeProvider()
                    .getClassNode(target.replace('.', '/'));
        } catch (Exception e) {
            // Unreadable is not the same as absent. Applying reports the real fault.
            return true;
        }
        if (shape.in(node)) {
            return true;
        }
        LOGGER.info("{} skipped: this Lost Cities has no {}, so {} does nothing here",
                mixin, wanted, setting);
        return false;
    }

    /** Whether the method calls {@code Random.nextInt(int, int)}, the call the repair adjusts. */
    private static boolean rollsBounded(ClassNode node, String name, String descriptor) {
        for (MethodNode method : node.methods) {
            if (!method.name.equals(name) || !method.desc.equals(descriptor)) {
                continue;
            }
            for (AbstractInsnNode insn : method.instructions) {
                if (insn.getOpcode() == Opcodes.INVOKEVIRTUAL
                        && insn instanceof MethodInsnNode call
                        && call.owner.equals("java/util/Random")
                        && call.name.equals("nextInt")
                        && call.desc.equals("(II)I")) {
                    return true;
                }
            }
        }
        return false;
    }

    @Override
    public void onLoad(String mixinPackage) {
    }

    @Override
    public String getRefMapperConfig() {
        return null;
    }

    @Override
    public void acceptTargets(Set<String> myTargets, Set<String> otherTargets) {
    }

    @Override
    public List<String> getMixins() {
        return null;
    }

    @Override
    public void preApply(String targetClassName, ClassNode targetClass, String mixinClassName,
                         IMixinInfo mixinInfo) {
    }

    @Override
    public void postApply(String targetClassName, ClassNode targetClass, String mixinClassName,
                          IMixinInfo mixinInfo) {
    }
}
