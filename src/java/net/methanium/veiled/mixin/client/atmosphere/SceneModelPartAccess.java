package net.methanium.veiled.mixin.client.atmosphere;

import java.util.List;
import java.util.Map;
import net.minecraft.client.model.geom.ModelPart;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

@Mixin(ModelPart.class)
public interface SceneModelPartAccess {
    @Accessor("cubes")
    List<ModelPart.Cube> veiled$cubes();

    @Accessor("children")
    Map<String, ModelPart> veiled$children();
}
