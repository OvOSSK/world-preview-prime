// Modified for Minecraft 26.3 Fabric in the OvOSSK fork with AI assistance. See NOTICE.
package dev.worldgen.world.preview.mixin.client;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.components.events.GuiEventListener;
import net.minecraft.client.gui.screens.Screen;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;
import org.spongepowered.asm.mixin.gen.Invoker;

@Mixin(Screen.class)
public interface ScreenAccessor {

    @Accessor
    Font getFont();

    @Accessor
    Minecraft getMinecraft();

    @Invoker("addRenderableWidget")
    GuiEventListener addPreviewWidget(GuiEventListener widget);

}
