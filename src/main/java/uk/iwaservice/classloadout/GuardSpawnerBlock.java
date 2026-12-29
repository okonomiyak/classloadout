package uk.iwaservice.classloadout;

import net.minecraft.core.BlockPos;
import net.minecraft.core.GlobalPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.IntegerProperty;
import net.minecraft.world.level.block.state.properties.RotationSegment;
import net.minecraft.world.phys.BlockHitResult;
import uk.iwaservice.classloadout.loadout.LoadoutManager;
import uk.iwaservice.classloadout.network.NetworkHandler;

/**
 * Right-clicking (OP only) opens {@code GuardSpawnerEditorScreen} with this
 * block's current config, sent fresh from the server every time (config
 * isn't broadcast globally like the whitelist/spawn kit - only the editing
 * OP ever needs one block's data). While configured, the block owns one guard
 * (tracked by UUID) and respawns it at the first air block above itself after the configured delay
 * once that guard actually dies - not merely when it wanders away or its chunk
 * unloads - see {@code ServerEvents#tickGuardSpawners}.
 */
public class GuardSpawnerBlock extends Block {

    /** Where spawned entities face, in 16 steps; 0 = south (yaw 0). */
    private static final IntegerProperty ROTATION = BlockStateProperties.ROTATION_16;

    public GuardSpawnerBlock(BlockBehaviour.Properties properties) {
        super(properties);
        registerDefaultState(defaultBlockState().setValue(ROTATION, 0));
    }

    @Override
    protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
        builder.add(ROTATION);
    }

    /** Spawns face the way the placer looks. */
    @Override
    public BlockState getStateForPlacement(BlockPlaceContext context) {
        return facing(defaultBlockState(), context.getRotation());
    }

    public static BlockState facing(BlockState state, float yaw) {
        return state.setValue(ROTATION, RotationSegment.convertToSegment(yaw));
    }

    public static float yaw(BlockState state) {
        return state.hasProperty(ROTATION) ? RotationSegment.convertToDegrees(state.getValue(ROTATION)) : 0;
    }

    @Override
    public InteractionResult use(BlockState state, Level level, BlockPos pos, Player player, InteractionHand hand,
                                  BlockHitResult hit) {
        if (level.isClientSide) {
            return InteractionResult.SUCCESS;
        }
        if (!(player instanceof ServerPlayer serverPlayer) || !player.hasPermissions(2)) {
            player.displayClientMessage(Component.translatable("classloadout.msg.guardspawner_op_only"), true);
            return InteractionResult.CONSUME;
        }
        GlobalPos gpos = GlobalPos.of(level.dimension(), pos);
        LoadoutManager manager = LoadoutManager.get(serverPlayer.server);
        NetworkHandler.sendOpenGuardSpawnerEditor(serverPlayer, pos, manager.getGuardSpawnerEntity(gpos),
                manager.getGuardSpawnerDelaySeconds(gpos), manager.getGuardSpawnerItems(gpos),
                manager.listGuardSpawnerTemplates());
        return InteractionResult.CONSUME;
    }

    @Override
    public void onRemove(BlockState state, Level level, BlockPos pos, BlockState newState, boolean isMoving) {
        if (!state.is(newState.getBlock()) && !level.isClientSide) {
            LoadoutManager.get(((net.minecraft.server.level.ServerLevel) level).getServer())
                    .removeGuardSpawner(GlobalPos.of(level.dimension(), pos));
        }
        super.onRemove(state, level, pos, newState, isMoving);
    }
}
