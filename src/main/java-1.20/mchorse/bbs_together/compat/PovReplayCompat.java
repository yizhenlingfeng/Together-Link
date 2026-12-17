package mchorse.bbs_together.compat;

import com.bawnorton.mixinsquared.adjuster.tools.AdjustableAnnotationNode;
import com.bawnorton.mixinsquared.adjuster.tools.AdjustableRedirectNode;
import com.bawnorton.mixinsquared.adjuster.tools.AdjustableWrapWithConditionNode;
import com.bawnorton.mixinsquared.api.MixinAnnotationAdjuster;
import net.fabricmc.loader.api.FabricLoader;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.Type;
import org.objectweb.asm.tree.AbstractInsnNode;
import org.objectweb.asm.tree.InsnNode;
import org.objectweb.asm.tree.MethodInsnNode;
import org.objectweb.asm.tree.MethodNode;
import org.objectweb.asm.tree.VarInsnNode;
import org.spongepowered.asm.mixin.transformer.ClassInfo;

import java.util.Arrays;
import java.util.List;

/** Let POV redirect the call and use Cubed's original resampling guard as a condition. */
public final class PovReplayCompat implements MixinAnnotationAdjuster {
    private static final String CUBED_MIXIN = "gbeic.bbsplusplus.mixin.client.ReplayActionSafetyMixin";
    private static final String ACTION = "mchorse/bbs_mod/actions/types/ActionClip";
    private static final String ENTITY_AND_FILM = "Lmchorse/bbs_mod/forms/entities/IEntity;Lmchorse/bbs_mod/film/Film;";
    private static final String ARGUMENTS = ENTITY_AND_FILM + "Lmchorse/bbs_mod/film/replays/Replay;I";
    private static final String APPLY = "(" + ARGUMENTS + ")V";
    private static final String REPLAY_METHOD = "applyClientActions";
    private static final String DEV_METHOD = REPLAY_METHOD + "(I" + ENTITY_AND_FILM + ")V";

    @Override
    public AdjustableAnnotationNode adjust(List<String> targets, String mixin, MethodNode handler,
                                           AdjustableAnnotationNode annotation) {
        if (!CUBED_MIXIN.equals(mixin) || !(annotation instanceof AdjustableRedirectNode redirect)
            || !targets.contains("mchorse.bbs_mod.film.replays.Replay")
            || !handler.name.equals("bbspp_cml$applyClientActionSafely")
            || !handler.desc.equals("(L" + ACTION + ";" + ARGUMENTS + ")V")
            || !FabricLoader.getInstance().isModLoaded("bbs_pov")) {
            return annotation;
        }

        // Loom adds the descriptor to Cubed's bare method name in development.
        List<String> methods = redirect.getMethod();
        if (!methods.equals(List.of(REPLAY_METHOD)) && !methods.equals(List.of(DEV_METHOD))) {
            return annotation;
        }
        if (!("L" + ACTION + ";applyClient" + APPLY).equals(redirect.getAt().getTarget()) || !convertGuard(handler)) {
            return annotation;
        }

        AdjustableWrapWithConditionNode condition = AdjustableWrapWithConditionNode.defaultNode();
        condition.setMethod(methods);
        condition.setAt(List.of(redirect.getAt()));
        condition.setRequire(redirect.getRequire());
        return condition;
    }

    private static boolean convertGuard(MethodNode handler) {
        // Cubed 3.5.9 forwards all five arguments or jumps to a shared return.
        // Preserve its policy and the branch labels, including the jump past the call.
        List<AbstractInsnNode> code = Arrays.stream(handler.instructions.toArray())
            .filter(insn -> insn.getOpcode() >= 0).toList();
        Type[] parameters = Type.getArgumentTypes(handler.desc);
        int last = code.size() - 1;
        int firstLoad = last - 1 - parameters.length;
        if (firstLoad < 0 || code.get(last).getOpcode() != Opcodes.RETURN
            || !(code.get(last - 1) instanceof MethodInsnNode call)
            || call.getOpcode() != Opcodes.INVOKEVIRTUAL
            || !call.owner.equals(ACTION) || !call.name.equals("applyClient") || !call.desc.equals(APPLY)) {
            return false;
        }
        for (AbstractInsnNode insn : code.subList(0, firstLoad)) {
            if (insn.getOpcode() == Opcodes.RETURN) return false;
        }
        List<AbstractInsnNode> loads = code.subList(firstLoad, last - 1);
        for (int i = 0; i < parameters.length; i++) {
            if (!(loads.get(i) instanceof VarInsnNode load) || load.var != i + 1
                || load.getOpcode() != parameters[i].getOpcode(Opcodes.ILOAD)) {
                return false;
            }
        }

        // Mixin has already indexed this method by its original descriptor.
        ClassInfo owner = ClassInfo.fromCache(CUBED_MIXIN);
        if (owner == null) return false;
        ClassInfo.Method method = owner.findMethod(handler, ClassInfo.INCLUDE_PRIVATE);
        if (method == null) return false;
        handler.desc = method.remapTo(Type.getMethodDescriptor(Type.BOOLEAN_TYPE, parameters));
        AbstractInsnNode end = code.get(last);
        loads.forEach(handler.instructions::remove);
        handler.instructions.insertBefore(call, new InsnNode(Opcodes.ICONST_1));
        handler.instructions.set(call, new InsnNode(Opcodes.IRETURN));
        handler.instructions.insertBefore(end, new InsnNode(Opcodes.ICONST_0));
        handler.instructions.set(end, new InsnNode(Opcodes.IRETURN));
        return true;
    }
}
