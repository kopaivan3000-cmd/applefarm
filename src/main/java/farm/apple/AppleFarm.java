package farm.apple;

import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.keybinding.v1.KeyBindingHelper;
import net.minecraft.block.BlockState;
import net.minecraft.block.Blocks;
import net.minecraft.client.MinecraftClient;
import net.minecraft.client.network.ClientPlayerEntity;
import net.minecraft.client.option.KeyBinding;
import net.minecraft.client.util.InputUtil;
import net.minecraft.item.HoeItem;
import net.minecraft.item.ItemStack;
import net.minecraft.item.Items;
import net.minecraft.registry.tag.BlockTags;
import net.minecraft.text.Text;
import net.minecraft.util.Hand;
import net.minecraft.util.hit.BlockHitResult;
import net.minecraft.util.hit.HitResult;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.Direction;
import net.minecraft.util.math.Vec3d;
import net.minecraft.world.RaycastContext;
import org.lwjgl.glfw.GLFW;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

public class AppleFarm implements ClientModInitializer {
    private KeyBinding toggle;
    private boolean enabled;
    private BlockPos spot;      // where the sapling goes
    private int hoeSlot;
    private int delay;

    @Override
    public void onInitializeClient() {
        toggle = KeyBindingHelper.registerKeyBinding(new KeyBinding(
                "key.applefarm.toggle", InputUtil.Type.KEYSYM, GLFW.GLFW_KEY_R, "category.applefarm"));
        ClientTickEvents.END_CLIENT_TICK.register(this::tick);
    }

    private void tick(MinecraftClient mc) {
        while (toggle.wasPressed()) {
            if (enabled) stop(mc, "выключено");
            else start(mc);
        }
        if (!enabled) return;
        if (mc.player == null || mc.world == null || mc.interactionManager == null) {
            enabled = false;
            return;
        }
        // Any open screen (chat, inventory, menu) pauses the farm
        if (mc.currentScreen != null) return;
        if (delay > 0) { delay--; return; }

        ClientPlayerEntity player = mc.player;
        player.getInventory().selectedSlot = hoeSlot;
        ItemStack hoe = player.getMainHandStack();
        if (!(hoe.getItem() instanceof HoeItem)) { stop(mc, "нет мотыги"); return; }
        if (hoe.getMaxDamage() - hoe.getDamage() <= 5) { stop(mc, "мотыга почти сломана"); return; }

        BlockState state = mc.world.getBlockState(spot);
        if (state.isAir()) plant(mc);
        else if (state.isOf(Blocks.OAK_SAPLING)) boneMeal(mc);
        else harvest(mc);
    }

    private void start(MinecraftClient mc) {
        if (mc.player == null) return;
        if (!(mc.player.getMainHandStack().getItem() instanceof HoeItem)
                || !mc.player.getOffHandStack().isOf(Items.BONE_MEAL)) {
            say(mc, "Мотыгу в первую руку, костную муку во вторую");
            return;
        }
        if (!(mc.crosshairTarget instanceof BlockHitResult hit) || hit.getType() != HitResult.Type.BLOCK) {
            say(mc, "Посмотри на землю, где будет расти дуб");
            return;
        }
        BlockPos looked = hit.getBlockPos();
        BlockState state = mc.world.getBlockState(looked);
        if (state.isOf(Blocks.OAK_SAPLING)) spot = looked.toImmutable();
        else if (state.isIn(BlockTags.DIRT)) spot = looked.up();
        else { say(mc, "Нужна земля, трава или дубовый саженец"); return; }
        hoeSlot = mc.player.getInventory().selectedSlot;
        enabled = true;
        say(mc, "Ферма яблок включена");
    }

    private void stop(MinecraftClient mc, String reason) {
        enabled = false;
        if (mc.interactionManager != null) mc.interactionManager.cancelBlockBreaking();
        say(mc, "Ферма: " + reason);
    }

    private void say(MinecraftClient mc, String text) {
        if (mc.player != null) mc.player.sendMessage(Text.literal(text), true);
    }

    private void plant(MinecraftClient mc) {
        ClientPlayerEntity player = mc.player;
        for (int slot = 0; slot < 9; slot++) {
            if (!player.getInventory().getStack(slot).isOf(Items.OAK_SAPLING)) continue;
            BlockPos ground = spot.down();
            Vec3d top = Vec3d.ofCenter(ground).add(0, 0.5, 0);
            lookAt(player, top);
            player.getInventory().selectedSlot = slot;
            mc.interactionManager.interactBlock(player, Hand.MAIN_HAND,
                    new BlockHitResult(top, Direction.UP, ground, false));
            player.swingHand(Hand.MAIN_HAND);
            delay = 6;
            return;
        }
        stop(mc, "нет дубовых саженцев в хотбаре");
    }

    private void boneMeal(MinecraftClient mc) {
        ClientPlayerEntity player = mc.player;
        if (!player.getOffHandStack().isOf(Items.BONE_MEAL)) { stop(mc, "кончилась костная мука"); return; }
        Vec3d center = Vec3d.ofCenter(spot);
        lookAt(player, center);
        mc.interactionManager.interactBlock(player, Hand.OFF_HAND,
                new BlockHitResult(center, Direction.UP, spot, false));
        player.swingHand(Hand.OFF_HAND);
        delay = 5;
    }

    // Break the visible oak leaves and logs within normal reach, highest first
    private void harvest(MinecraftClient mc) {
        ClientPlayerEntity player = mc.player;
        Vec3d eye = player.getEyePos();
        double reach = player.getBlockInteractionRange();

        List<BlockPos> targets = new ArrayList<>();
        for (BlockPos p : BlockPos.iterate(spot.add(-3, 0, -3), spot.add(3, 8, 3))) {
            if (isTree(mc.world.getBlockState(p)) && eye.distanceTo(Vec3d.ofCenter(p)) <= reach) {
                targets.add(p.toImmutable());
            }
        }
        targets.sort(Comparator.comparingInt((BlockPos p) -> p.getY()).reversed());

        for (BlockPos p : targets) {
            BlockHitResult hit = mc.world.raycast(new RaycastContext(eye, Vec3d.ofCenter(p),
                    RaycastContext.ShapeType.OUTLINE, RaycastContext.FluidHandling.NONE, player));
            if (hit.getType() != HitResult.Type.BLOCK) continue;
            if (!isTree(mc.world.getBlockState(hit.getBlockPos()))) continue;
            lookAt(player, hit.getPos());
            mc.interactionManager.updateBlockBreakingProgress(hit.getBlockPos(), hit.getSide());
            player.swingHand(Hand.MAIN_HAND);
            return;
        }
        delay = 20; // nothing reachable: wait
    }

    private boolean isTree(BlockState state) {
        return state.isOf(Blocks.OAK_LEAVES) || state.isOf(Blocks.OAK_LOG);
    }

    private void lookAt(ClientPlayerEntity player, Vec3d target) {
        Vec3d d = target.subtract(player.getEyePos());
        double flat = Math.sqrt(d.x * d.x + d.z * d.z);
        player.setYaw((float) Math.toDegrees(Math.atan2(d.z, d.x)) - 90f);
        player.setPitch((float) -Math.toDegrees(Math.atan2(d.y, flat)));
    }
}
