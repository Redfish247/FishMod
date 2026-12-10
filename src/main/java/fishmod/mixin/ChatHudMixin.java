package fishmod.mixin;

import fishmod.utils.config.values.FishSettings;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.regex.Matcher;
import java.util.regex.Pattern;
import net.minecraft.client.gui.components.ChatComponent;
import net.minecraft.client.multiplayer.chat.GuiMessageSource;
import net.minecraft.client.multiplayer.chat.GuiMessageTag;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MessageSignature;

@Mixin(ChatComponent.class)
public class ChatHudMixin {

    private static final Pattern FROM_MSG = Pattern.compile("^From (?:\\[[^\\]]+\\] )*(\\w+): (.+)$");

    @Inject(method = "addMessage(Lnet/minecraft/network/chat/Component;Lnet/minecraft/network/chat/MessageSignature;Lnet/minecraft/client/multiplayer/chat/GuiMessageSource;Lnet/minecraft/client/multiplayer/chat/GuiMessageTag;)V",
            at = @At("HEAD"), cancellable = true)
    private void onAddMessage(Component message, MessageSignature signature, GuiMessageSource source, GuiMessageTag tag, CallbackInfo ci) {
        try {
            if (fishmod.features.extras.ChatHideState.consumeHidden(message)) { ci.cancel(); return; }
            if (fishmod.features.general.Screenshots.onChat(message)) { ci.cancel(); return; }
            String messageText = message.getString();
            String plain = fishmod.utils.TextStrip.plain(messageText);
            fishmod.features.general.Ragnarock.checkP5Taunt(messageText);

            Component folded = fishmod.features.chat.ChatFilter.rewrite(message, plain);
            if (folded != null) {
                ci.cancel();
                ((ChatComponent) (Object) this).addClientSystemMessage(folded);
                return;
            }
            if (fishmod.features.chat.ChatFilter.isCallerLine(message, plain) || fishmod.features.chat.ChatFilter.shouldHide(message, plain)) {
                if (!messageText.isBlank()) fishmod.features.extras.ChatHideState.dropPrecedingBlank((ChatComponent) (Object) this);
                fishmod.features.extras.ChatHideState.noteSuppressed();
                ci.cancel();
                return;
            }
            if (fishmod.features.extras.ChatRuleHandler.shouldHideAtDisplay(message, plain)) {
                fishmod.features.extras.ChatHideState.dropPrecedingBlank((ChatComponent) (Object) this);
                fishmod.features.extras.ChatHideState.noteSuppressed();
                ci.cancel();
                return;
            }
            if (fishmod.features.extras.ChatHideState.shouldSwallowBlank(message, plain)) { ci.cancel(); return; }

            if (!FishSettings.chatParty && !FishSettings.chatGuild
                    && !FishSettings.chatPrivate && !FishSettings.chatAll && !FishSettings.pfStatsEnabled
                    && !(FishSettings.chatFeatureEnabled && FishSettings.chatCompact)
                    && System.currentTimeMillis() - fishmod.features.dungeon.ChatCommandState.lastPartyCommandAt >= 6000) {
                return;
            }

            if (System.currentTimeMillis() - fishmod.features.dungeon.ChatCommandState.lastPartyCommandAt < 6000) {
                if (plain.startsWith("Unknown party command")
                        || plain.startsWith("You are sending commands too fast")
                        || plain.startsWith("You cannot use party commands here")) {
                    ci.cancel();
                    return;
                }
            }

            if (FishSettings.pfStatsEnabled) {
                Matcher pfm = FROM_MSG.matcher(plain);
                if (pfm.find()) fishmod.features.party.PartyFinderStats.onWhisper(pfm.group(1));
            }

            if (FishSettings.chatFeatureEnabled && FishSettings.chatCompact
                    && fishmod.features.chat.CompactChat.tryCompact(message, (ChatComponent) (Object) this, ci)) return;
        } catch (Throwable t) {
            fishmod.utils.debug.FishDiag.fail("ChatHudMixin.1", "chat addMessage hook failed", t);
        }
    }
}