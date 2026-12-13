package fishmod.mixin;

import fishmod.cosmetic.NametagStatsHolder;
import fishmod.cosmetic.ScaleHolder;
import fishmod.cosmetic.TintHolder;
import net.minecraft.client.renderer.entity.state.EntityRenderState;
import net.minecraft.network.chat.Component;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;

import java.util.List;

@Mixin(EntityRenderState.class)
public class EntityRenderStateMixin implements ScaleHolder, NametagStatsHolder, TintHolder {
    @Unique private int fishmod$tint = 0;
    @Unique private float fishmod$scaleX = 1.0f;
    @Unique private float fishmod$scaleY = 1.0f;
    @Unique private float fishmod$scaleZ = 1.0f;
    @Unique private List<Component> fishmod$nametagStats = null;

    @Override public float fishmod$getScaleX() { return fishmod$scaleX; }
    @Override public float fishmod$getScaleY() { return fishmod$scaleY; }
    @Override public float fishmod$getScaleZ() { return fishmod$scaleZ; }
    @Override public void fishmod$setScale(float x, float y, float z) {
        fishmod$scaleX = x; fishmod$scaleY = y; fishmod$scaleZ = z;
    }

    @Override public List<Component> fishmod$getNametagStats() { return fishmod$nametagStats; }
    @Override public void fishmod$setNametagStats(List<Component> lines) { fishmod$nametagStats = lines; }

    @Override public int fishmod$getTint() { return fishmod$tint; }
    @Override public void fishmod$setTint(int argb) { fishmod$tint = argb; }
}
