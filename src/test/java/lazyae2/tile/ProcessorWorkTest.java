/*
 * Copyright (c) 2026 Lazy AE2 UD contributors
 *
 * MIT with the "Good, not Evil" clause; see LICENSE.md.
 */

package lazyae2.tile;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.File;
import java.lang.reflect.Field;
import java.lang.reflect.Proxy;
import java.nio.file.Files;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import net.minecraft.init.Bootstrap;
import net.minecraft.init.Items;
import net.minecraft.item.ItemStack;
import net.minecraft.item.crafting.Ingredient;
import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.tileentity.TileEntity;
import net.minecraftforge.fml.common.FMLCommonHandler;
import net.minecraftforge.fml.relauncher.FMLInjectionData;
import net.minecraftforge.fml.relauncher.Side;
import net.minecraftforge.items.IItemHandlerModifiable;

import lazyae2.core.LazyAE2Config;
import lazyae2.recipe.LazyRecipes;
import lazyae2.recipe.PurifyRecipe;

/**
 * How far along a machine is, over a save and a change of recipe.
 */
final class ProcessorWorkTest {

    @BeforeAll
    static void setUp() throws Exception {
        Bootstrap.register();
        final File config = Files.createTempDirectory("lazyae2-config").toFile();
        config.deleteOnExit();
        final Field home = FMLInjectionData.class.getDeclaredField("minecraftHome");
        home.setAccessible(true);
        home.set(null, config);
        LazyAE2Config.init(config);
        fakeServerSide();
        TileEntity.register("threng:work_test", TileCentrifuge.class);
        LazyRecipes.centrifuge().add(new PurifyRecipe(Ingredient.fromItem(Items.COAL), new ItemStack(Items.DIAMOND)));
        LazyRecipes.centrifuge().add(new PurifyRecipe(Ingredient.fromItem(Items.STICK), new ItemStack(Items.DIAMOND)));
    }

    @AfterAll
    static void tearDown() {
        LazyRecipes.centrifuge().clear();
    }

    private static void fakeServerSide() throws Exception {
        final Class<?> handlerType = Class.forName("net.minecraftforge.fml.common.IFMLSidedHandler");
        final Object delegate = Proxy.newProxyInstance(handlerType.getClassLoader(), new Class<?>[] { handlerType },
                (proxy, method, args) -> "getSide".equals(method.getName()) ? Side.SERVER : null);
        final Field field = FMLCommonHandler.class.getDeclaredField("sidedDelegate");
        field.setAccessible(true);
        field.set(FMLCommonHandler.instance(), delegate);
    }

    private static void feed(final TileCentrifuge machine, final ItemStack stack) {
        ((IItemHandlerModifiable) machine.getInputSlot()).setStackInSlot(0, stack);
    }

    @Test
    void theWorkDoneOutlivesAReload() {
        final TileCentrifuge before = new TileCentrifuge();
        feed(before, new ItemStack(Items.COAL));
        final NBTTagCompound saved = before.writeToNBT(new NBTTagCompound());
        saved.setInteger("work", 50);

        final TileCentrifuge after = new TileCentrifuge();
        after.readFromNBT(saved);
        assertTrue(after.recomputeCanWork());
        assertEquals(50, after.getWork());

        feed(after, new ItemStack(Items.STICK));
        assertTrue(after.recomputeCanWork());
        assertEquals(0, after.getWork(), "another recipe starts from nothing");
    }
}
