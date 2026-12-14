package fishmod.mixin;

import fishmod.features.visuals.ClassicPack;
import net.minecraft.resources.Identifier;
import net.minecraft.server.packs.resources.FallbackResourceManager;
import net.minecraft.server.packs.resources.Resource;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** OG text colours: use the vanilla text shaders instead of the ones from Hypixel's SkyBlock pack. */
@Mixin(FallbackResourceManager.class)
public abstract class ClassicColorMixin {
    @Shadow public abstract List<Resource> getResourceStack(Identifier location);

    @com.llamalad7.mixinextras.injector.ModifyReturnValue(method = "listResources", at = @At("RETURN"), require = 0)
    private Map<Identifier, Resource> fishmod$ogTextColors(Map<Identifier, Resource> original, String path, java.util.function.Predicate<Identifier> filter) {
        try {
            if (!ClassicPack.ogColors()) return original;
            Map<Identifier, Resource> result = new HashMap<>(original);
            boolean changed = false;
            for (Identifier loc : new ArrayList<>(result.keySet())) {
                if (!ClassicPack.isTextShader(loc)) continue;
                Resource picked = null;
                for (Resource r : getResourceStack(loc)) {
                    if (!ClassicPack.isSkyblockPackSource(r.sourcePackId())) picked = r;
                }
                if (picked != null) { result.put(loc, picked); changed = true; }
            }
            if (changed) return result;
        } catch (Throwable t) {
            fishmod.utils.debug.FishDiag.fail("ClassicColorMixin.1", "OG text colours failed", t);
        }
        return original;
    }
}
