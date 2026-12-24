/*
 * Copyright (c) 2020 E. Geng
 * Copyright (c) 2026 Lazy AE2 UD contributors
 *
 * MIT with the "Good, not Evil" clause; see LICENSE.md.
 */

package lazyae2.block;

import java.util.Locale;
import java.util.function.Supplier;

import javax.annotation.Nullable;

import net.minecraft.block.Block;
import net.minecraft.block.material.Material;
import net.minecraft.block.properties.IProperty;
import net.minecraft.block.properties.PropertyBool;
import net.minecraft.block.properties.PropertyDirection;
import net.minecraft.block.properties.PropertyEnum;
import net.minecraft.block.state.BlockStateContainer;
import net.minecraft.block.state.IBlockState;
import net.minecraft.creativetab.CreativeTabs;
import net.minecraft.entity.EntityLivingBase;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.item.ItemStack;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.EnumHand;
import net.minecraft.util.IStringSerializable;
import net.minecraft.util.NonNullList;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.IBlockAccess;
import net.minecraft.world.World;

import lazyae2.LazyAE2;
import lazyae2.core.LazyAE2Config;
import lazyae2.core.LazyAE2Tab;
import lazyae2.core.Registration;
import lazyae2.tile.TileAggregator;
import lazyae2.tile.TileCentrifuge;
import lazyae2.tile.TileEnergizer;
import lazyae2.tile.TileLevelMaintainer;
import lazyae2.tile.TilePau;
import lazyae2.tile.TileEtcher;
import lazyae2.tile.IMachineTile;
import appeng.api.util.AEPartLocation;
import appeng.core.sync.GuiBridge;
import appeng.items.tools.quartz.ToolQuartzCuttingKnife;
import appeng.tile.AEBaseInvTile;
import appeng.util.Platform;
import appeng.util.helpers.ItemHandlerUtil;

/**
 * Every machine of this mod is one block with a subtype each, as the old mod had it: the subtype is the
 * metadata a saved world holds.
 */
public final class BlockMachine extends Block {

    public static final PropertyEnum<Type> TYPE = PropertyEnum.create("type", Type.class);
    public static final PropertyDirection FACING = PropertyDirection.create("facing", EnumFacing.Plane.HORIZONTAL);
    public static final PropertyBool ACTIVE = PropertyBool.create("active");

    /**
     * Each machine keeps the metadata the old mod gave it, whatever order they are written in here: the
     * metadata is how a machine a world holds is found again.
     */
    public enum Type implements IStringSerializable {

        AGGREGATOR(0, LazyAE2Config.AGGREGATOR, TileAggregator::new),
        CENTRIFUGE(1, LazyAE2Config.CENTRIFUGE, TileCentrifuge::new),
        ETCHER(2, LazyAE2Config.ETCHER, TileEtcher::new),
        PAU(3, LazyAE2Config.PAU, TilePau::new),
        LEVEL_MAINTAINER(4, LazyAE2Config.LEVEL_MAINTAINER, TileLevelMaintainer::new),
        ENERGIZER(5, LazyAE2Config.ENERGIZER, TileEnergizer::new);

        private static final Type[] VALUES = values();

        private final int meta;
        /** The section this machine is tuned in, which is not always what the block is called. */
        private final String config;
        private final Supplier<AEBaseInvTile> factory;

        Type(final int meta, final String config, final Supplier<AEBaseInvTile> factory) {
            this.meta = meta;
            this.config = config;
            this.factory = factory;
        }

        public String getConfigKey() {
            return this.config;
        }

        public int getMeta() {
            return this.meta;
        }

        /**
         * @return this machine as an item, or nothing while the block is switched off in the config
         */
        public ItemStack newStack(final int count) {
            return Registration.machine == null ? ItemStack.EMPTY
                    : new ItemStack(Registration.machine, count, this.meta);
        }

        @Override
        public String getName() {
            return this.name().toLowerCase(Locale.ROOT);
        }

        public AEBaseInvTile createTile() {
            return this.factory.get();
        }

        public boolean isEnabled() {
            return LazyAE2Config.instance().isEnabled(this.config);
        }

        /**
         * A metadata no machine claims - one of this mod's own, not written yet - reads as the first.
         */
        public static Type of(final int meta) {
            for (final Type type : VALUES) {
                if (type.meta == meta) {
                    return type;
                }
            }
            return AGGREGATOR;
        }

        public static Type[] all() {
            return VALUES;
        }
    }

    public BlockMachine() {
        super(Material.IRON);
        this.setHardness(6F);
        this.setCreativeTab(LazyAE2Tab.INSTANCE);
        this.setDefaultState(this.blockState.getBaseState()
                .withProperty(TYPE, Type.AGGREGATOR)
                .withProperty(FACING, EnumFacing.NORTH)
                .withProperty(ACTIVE, false));
    }

    @Override
    protected BlockStateContainer createBlockState() {
        return new BlockStateContainer(this, new IProperty[] { TYPE, FACING, ACTIVE });
    }

    @Override
    public IBlockState getStateFromMeta(final int meta) {
        return this.getDefaultState().withProperty(TYPE, Type.of(meta));
    }

    @Override
    public int getMetaFromState(final IBlockState state) {
        return state.getValue(TYPE).getMeta();
    }

    @SuppressWarnings("deprecation")
    @Override
    public IBlockState getActualState(final IBlockState state, final IBlockAccess world, final BlockPos pos) {
        final TileEntity tile = world.getTileEntity(pos);
        if (!(tile instanceof IMachineTile)) {
            return state;
        }
        final IMachineTile machine = (IMachineTile) tile;
        return state.withProperty(FACING, machine.getFront()).withProperty(ACTIVE, machine.isWorking());
    }

    @Override
    public int damageDropped(final IBlockState state) {
        return this.getMetaFromState(state);
    }

    @Override
    public boolean hasTileEntity(final IBlockState state) {
        return true;
    }

    @Nullable
    @Override
    public TileEntity createTileEntity(final World world, final IBlockState state) {
        return state.getValue(TYPE).createTile();
    }

    @Override
    public void onBlockPlacedBy(final World world, final BlockPos pos, final IBlockState state,
            final EntityLivingBase placer, final ItemStack stack) {
        final TileEntity tile = world.getTileEntity(pos);
        if (tile instanceof IMachineTile) {
            ((IMachineTile) tile).setFront(placer.getHorizontalFacing().getOpposite());
        }
    }

    @Override
    public boolean onBlockActivated(final World world, final BlockPos pos, final IBlockState state,
            final EntityPlayer player, final EnumHand hand, final EnumFacing facing, final float hitX, final float hitY,
            final float hitZ) {
        if (world.isRemote) {
            return true;
        }

        final ItemStack held = player.getHeldItem(hand);
        if (player.isSneaking() && Platform.isWrench(player, held, pos)) {
            Dismantling.dismantle(this, world, pos, state, player);
            return true;
        }

        final TileEntity tile = world.getTileEntity(pos);
        // The knife renames a machine here, as it renames AE2's own blocks
        if (tile instanceof IMachineTile && held.getItem() instanceof ToolQuartzCuttingKnife) {
            Platform.openGUI(player, tile, AEPartLocation.fromFacing(facing), GuiBridge.GUI_RENAMER);
            return true;
        }

        if (tile instanceof IMachineTile) {
            player.openGui(LazyAE2.instance, state.getValue(TYPE).getMeta(), world, pos.getX(), pos.getY(), pos.getZ());
        }
        return true;
    }

    @Override
    public boolean rotateBlock(final World world, final BlockPos pos, final EnumFacing axis) {
        final TileEntity tile = world.getTileEntity(pos);
        if (!(tile instanceof IMachineTile)) {
            return false;
        }
        final IMachineTile machine = (IMachineTile) tile;
        if (axis == EnumFacing.UP) {
            machine.setFront(machine.getFront().rotateY());
        } else if (axis == EnumFacing.DOWN) {
            machine.setFront(machine.getFront().rotateYCCW());
        } else {
            machine.setFront(axis == machine.getFront() ? axis.getOpposite() : axis);
        }
        return true;
    }

    @Nullable
    @Override
    public EnumFacing[] getValidRotations(final World world, final BlockPos pos) {
        return EnumFacing.HORIZONTALS;
    }

    @Override
    public void breakBlock(final World world, final BlockPos pos, final IBlockState state) {
        final TileEntity tile = world.getTileEntity(pos);
        if (tile instanceof AEBaseInvTile) {
            final NonNullList<ItemStack> drops = NonNullList.create();
            ((AEBaseInvTile) tile).getDrops(world, pos, drops);
            // A window still open on the machine this tick must find nothing; a maintainer's rows are only ghosts
            if (!(tile instanceof TileLevelMaintainer)) {
                ItemHandlerUtil.clear(((AEBaseInvTile) tile).getInternalInventory());
            }
            Dismantling.drop(world, pos, drops);
        }
        super.breakBlock(world, pos, state);
    }

    @Override
    public void getSubBlocks(final CreativeTabs tab, final NonNullList<ItemStack> items) {
        for (final Type type : Type.all()) {
            if (type.isEnabled()) {
                items.add(new ItemStack(this, 1, type.getMeta()));
            }
        }
    }
}
