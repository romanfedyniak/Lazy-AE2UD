/*
 * Copyright (c) 2020 E. Geng
 * Copyright (c) 2026 Lazy AE2 UD contributors
 *
 * MIT with the "Good, not Evil" clause; see LICENSE.md.
 */

package lazyae2.tile;

import java.util.concurrent.ExecutionException;
import java.util.concurrent.Future;

import com.google.common.collect.ImmutableSet;

import net.minecraft.nbt.NBTTagCompound;
import net.minecraft.world.World;

import appeng.api.AEApi;
import appeng.api.networking.IGrid;
import appeng.api.networking.crafting.CraftingSubmitErrorCode;
import appeng.api.networking.crafting.ICraftingGrid;
import appeng.api.networking.crafting.ICraftingJob;
import appeng.api.networking.crafting.ICraftingLink;
import appeng.api.networking.crafting.ICraftingRequester;
import appeng.api.networking.crafting.ICraftingSubmitResult;
import appeng.api.networking.crafting.UnsuitableCpus;
import appeng.api.networking.security.IActionSource;
import appeng.api.stacks.AEKey;
import appeng.api.stacks.GenericStack;

/**
 * One crafting job per row, from the moment it is planned to the moment the network says it is done.
 * <p>
 * A job is not ordered in one go: asking for it returns a plan that is worked out on another thread, so a row
 * holds that plan until it is ready and only then submits it. Until the link that comes back is gone, the row
 * asks for nothing more.
 */
final class CraftTracker {

    /**
     * What one step of a row came to: whether the machine should keep looking, and whether the row has to
     * wait before asking for the same thing again.
     */
    enum Step {
        /** Nothing to carry: a job is already running, or the row is not asking for anything. */
        NOTHING,
        /** A plan was started, is still being worked out, or a job went to a processor. */
        WORKING,
        /** The network will not make this as things stand, so asking again at once is wasted work. */
        REFUSED
    }

    private final ICraftingRequester owner;
    private final int rows;

    private final Future<ICraftingJob>[] plans;
    /** How much each plan makes. */
    private final long[] planned;
    /** A finished plan that found no processor and is kept until one is free. */
    private final boolean[] waiting;
    private final ICraftingLink[] links;

    @SuppressWarnings("unchecked")
    CraftTracker(final ICraftingRequester owner, final int rows) {
        this.owner = owner;
        this.rows = rows;
        this.plans = new Future[rows];
        this.planned = new long[rows];
        this.waiting = new boolean[rows];
        this.links = new ICraftingLink[rows];
    }

    /**
     * Carries a row one step: with nothing in hand it plans a job, and with a plan that is ready it submits
     * it. Called every time the row is looked at, however much is missing, because a plan already being
     * worked out still has to be picked up.
     *
     * @param amount what the row is short of, which is not read while a plan is being worked out
     * @param craftable whether the row is short of anything at all, and the network can make it
     * @param free whether a processor is free to take the job
     */
    Step request(final int row, final AEKey what, final long amount, final boolean craftable, final boolean free,
            final World world, final IGrid grid, final ICraftingGrid crafting, final IActionSource source) {
        if (this.links[row] != null) {
            return Step.NOTHING;
        }

        if (this.waiting[row] && (!craftable || amount != this.planned[row])) {
            // Nobody needs it any more, or not that much of it
            this.dropPlan(row);
        }

        final Future<ICraftingJob> plan = this.plans[row];
        if (plan == null) {
            if (!craftable || !free) {
                return Step.NOTHING;
            }
            this.plans[row] = crafting.beginCraftingJob(world, grid, source, new GenericStack(what, amount), null);
            this.planned[row] = amount;
            return Step.WORKING;
        }

        if (!plan.isDone()) {
            // The answer is what the row is waiting for, so the machine keeps looking often until it comes
            return Step.WORKING;
        }
        if (this.waiting[row] && !free) {
            return Step.NOTHING;
        }

        this.plans[row] = null;
        this.waiting[row] = false;
        try {
            final ICraftingJob job = plan.get();
            // A simulation is the network saying it cannot actually make this, and submitting one would
            // start a job that waits for something nobody is making.
            if (job == null || job.isSimulation()) {
                return Step.REFUSED;
            }
            final ICraftingSubmitResult answer = crafting.submitJob(job, this.owner, null, false, source);
            final ICraftingLink link = answer.link();
            if (link == null) {
                if (!isPassing(answer)) {
                    return Step.REFUSED;
                }
                // The plan is still good, all it lacks is a processor
                this.plans[row] = plan;
                this.waiting[row] = true;
                return Step.NOTHING;
            }
            this.links[row] = link;
            return Step.WORKING;
        } catch (final InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            return Step.NOTHING;
        } catch (final ExecutionException failed) {
            return Step.REFUSED;
        }
    }

    /**
     * Whether a job was turned away by something that passes on its own. A processor that is merely busy
     * frees up without anyone doing anything, but a job no processor is big enough for will be turned away
     * just as surely next tick.
     */
    private static boolean isPassing(final ICraftingSubmitResult answer) {
        final CraftingSubmitErrorCode error = answer.errorCode();
        if (error == CraftingSubmitErrorCode.NO_SUITABLE_CPU_FOUND && answer.errorDetail() instanceof UnsuitableCpus) {
            final UnsuitableCpus cpus = (UnsuitableCpus) answer.errorDetail();
            return cpus.busy() > 0 || cpus.offline() > 0;
        }
        return error == CraftingSubmitErrorCode.NO_CPU_FOUND || error == CraftingSubmitErrorCode.CPU_BUSY
                || error == CraftingSubmitErrorCode.CPU_OFFLINE;
    }

    /** Whether a job that row ordered is running. */
    boolean isRunning(final int row) {
        return this.links[row] != null;
    }

    /** Whether a plan for that row is still being worked out. */
    boolean isPlanning(final int row) {
        return this.plans[row] != null && !this.waiting[row];
    }

    /** Whether a plan for that row is ready and only waits for a processor. */
    boolean isWaiting(final int row) {
        return this.waiting[row];
    }

    /**
     * @return the row that ordered that job, or -1
     */
    int rowOf(final ICraftingLink link) {
        for (int row = 0; row < this.rows; row++) {
            if (this.links[row] == link) {
                return row;
            }
        }
        return -1;
    }

    /**
     * A job that ended, one way or the other. Its row is free again.
     */
    void forget(final ICraftingLink link) {
        final int row = this.rowOf(link);
        if (row >= 0) {
            this.links[row] = null;
        }
    }

    /**
     * A row that no longer asks for anything: a plan still being worked out is thrown away, and a job already
     * running is cancelled.
     */
    void clear(final int row) {
        this.dropPlan(row);
        if (this.links[row] != null) {
            this.links[row].cancel();
            this.links[row] = null;
        }
    }

    /** Every plan is thrown away and every job kept: a plan is made of what one network has and can make. */
    void dropPlans() {
        for (int row = 0; row < this.rows; row++) {
            this.dropPlan(row);
        }
    }

    private void dropPlan(final int row) {
        if (this.plans[row] != null) {
            this.plans[row].cancel(true);
            this.plans[row] = null;
        }
        this.waiting[row] = false;
    }

    ImmutableSet<ICraftingLink> getRequestedJobs() {
        final ImmutableSet.Builder<ICraftingLink> jobs = ImmutableSet.builder();
        for (final ICraftingLink link : this.links) {
            if (link != null) {
                jobs.add(link);
            }
        }
        return jobs.build();
    }

    void writeToNBT(final NBTTagCompound data) {
        for (int row = 0; row < this.rows; row++) {
            final ICraftingLink link = this.links[row];
            if (link != null) {
                final NBTTagCompound saved = new NBTTagCompound();
                link.writeToNBT(saved);
                data.setTag("link" + row, saved);
            }
        }
    }

    void readFromNBT(final NBTTagCompound data) {
        for (int row = 0; row < this.rows; row++) {
            final NBTTagCompound saved = data.getCompoundTag("link" + row);
            if (!saved.isEmpty()) {
                this.links[row] = AEApi.instance().storage().loadCraftingLink(saved, this.owner);
            }
        }
    }
}
