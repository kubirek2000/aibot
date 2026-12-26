package pl.aibot;

import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.message.v1.ClientReceiveMessageEvents;
import net.fabricmc.fabric.api.client.message.v1.ClientSendMessageEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import pl.aibot.core.AiBotGui;
import pl.aibot.core.AiBotKeys;
import pl.aibot.core.BotController;
import pl.aibot.core.ChatCommands;

/** Punkt wejścia moda: rejestruje zdarzenia Fabric API. */
public class AiBotClient implements ClientModInitializer {
    @Override
    public void onInitializeClient() {
        BotController bot = BotController.INSTANCE;
        bot.config.load();
        bot.learning.load();
        bot.duels.load();

        AiBotKeys.register();
        ClientTickEvents.END_CLIENT_TICK.register(AiBotKeys::tick);

        // Zaproszenia na duel i komunikaty o meczu (tylko wiadomości systemowe)
        ClientReceiveMessageEvents.GAME.register((message, overlay) -> {
            if (overlay) return;
            bot.duels.onMessage(bot, message);
            bot.toggle.onChat(bot, message.getString());
        });

        // false = wiadomość NIE zostaje wysłana na serwer
        ClientSendMessageEvents.ALLOW_CHAT.register(ChatCommands::allow);

        ClientTickEvents.END_CLIENT_TICK.register(bot::tick);
        ClientTickEvents.END_CLIENT_TICK.register(AiBotGui::tick);

        // Zdarzenie rozłączenia może przyjść z wątku sieciowego, stąd execute()
        ClientPlayConnectionEvents.DISCONNECT.register((handler, client) ->
                client.execute(() -> {
                    // W kolejce serwer potrafi przerzucać między arenami: nie wyłączamy się od razu
                    if (bot.duels.active()) bot.input.releaseAll(client);
                    else bot.disable("rozłączono");
                }));
    }
}
