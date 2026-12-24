/*
 * Copyright (c) 2026 Lazy AE2 UD contributors
 *
 * MIT with the "Good, not Evil" clause; see LICENSE.md.
 */

package lazyae2.tile;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Proxy;
import java.util.concurrent.CompletableFuture;

import javax.annotation.Nullable;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import net.minecraft.init.Bootstrap;
import net.minecraft.init.Items;
import net.minecraft.item.ItemStack;

import appeng.api.networking.crafting.CraftingSubmitErrorCode;
import appeng.api.networking.crafting.ICraftingGrid;
import appeng.api.networking.crafting.ICraftingJob;
import appeng.api.networking.crafting.ICraftingLink;
import appeng.api.networking.crafting.ICraftingSubmitResult;
import appeng.api.networking.crafting.UnsuitableCpus;
import appeng.api.stacks.AEItemKey;

/**
 * What becomes of a row's plan when the network turns the job away.
 */
final class CraftTrackerTest {

    private int plans;
    private int submits;
    @Nullable
    private UnsuitableCpus refusal;
    private ICraftingGrid crafting;
    private CraftTracker tracker;

    @BeforeAll
    static void setUp() {
        Bootstrap.register();
    }

    @BeforeEach
    void newNetwork() {
        this.plans = 0;
        this.submits = 0;
        this.refusal = null;
        final ICraftingJob job = fake(ICraftingJob.class, (proxy, method, args) ->
                "isSimulation".equals(method.getName()) ? false : null);
        final ICraftingLink link = fake(ICraftingLink.class, (proxy, method, args) -> null);
        this.crafting = fake(ICraftingGrid.class, (proxy, method, args) -> {
            switch (method.getName()) {
                case "beginCraftingJob":
                    this.plans++;
                    return CompletableFuture.completedFuture(job);
                case "submitJob":
                    this.submits++;
                    return this.answer(link);
                default:
                    throw new AssertionError(method);
            }
        });
        this.tracker = new CraftTracker(null, 1);
    }

    private ICraftingSubmitResult answer(final ICraftingLink link) {
        final UnsuitableCpus why = this.refusal;
        return new ICraftingSubmitResult() {

            @Nullable
            @Override
            public CraftingSubmitErrorCode errorCode() {
                return why == null ? null : CraftingSubmitErrorCode.NO_SUITABLE_CPU_FOUND;
            }

            @Nullable
            @Override
            public Object errorDetail() {
                return why;
            }

            @Nullable
            @Override
            public ICraftingLink link() {
                return why == null ? link : null;
            }
        };
    }

    private static <T> T fake(final Class<T> type, final InvocationHandler handler) {
        return type.cast(Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[] { type }, handler));
    }

    private CraftTracker.Step step(final long amount, final boolean craftable, final boolean free) {
        return this.tracker.request(0, AEItemKey.of(new ItemStack(Items.STICK)), amount, craftable, free, null, null,
                this.crafting, null);
    }

    @Test
    void aPlanThatLostTheProcessorWaitsForTheNextOne() {
        this.step(16, true, true);
        this.refusal = new UnsuitableCpus(0, 1, 0, 0);
        assertEquals(CraftTracker.Step.NOTHING, this.step(16, true, true));
        assertTrue(this.tracker.isWaiting(0));
        assertFalse(this.tracker.isPlanning(0));

        // Not offered while every processor is known to be busy
        this.step(16, true, false);
        assertEquals(1, this.submits);

        this.refusal = null;
        assertEquals(CraftTracker.Step.WORKING, this.step(16, true, true));
        assertTrue(this.tracker.isRunning(0));
        assertFalse(this.tracker.isWaiting(0));
        assertEquals(1, this.plans);
    }

    @Test
    void aPlanNoProcessorIsBigEnoughForIsRefused() {
        this.step(16, true, true);
        this.refusal = new UnsuitableCpus(0, 0, 2, 1);
        assertEquals(CraftTracker.Step.REFUSED, this.step(16, true, true));
        assertFalse(this.tracker.isWaiting(0));
    }

    @Test
    void aWaitingPlanNobodyNeedsAnyMoreIsThrownAway() {
        this.step(16, true, true);
        this.refusal = new UnsuitableCpus(0, 1, 0, 0);
        this.step(16, true, true);

        this.refusal = null;
        assertEquals(CraftTracker.Step.NOTHING, this.step(0, false, false));
        assertFalse(this.tracker.isWaiting(0));
        assertEquals(1, this.submits);
    }

    @Test
    void aWaitingPlanForAnotherAmountIsMadeAnew() {
        this.step(16, true, true);
        this.refusal = new UnsuitableCpus(1, 0, 0, 0);
        this.step(16, true, true);

        this.step(32, true, true);
        assertEquals(2, this.plans);
        assertEquals(1, this.submits);
        assertTrue(this.tracker.isPlanning(0));
    }
}
