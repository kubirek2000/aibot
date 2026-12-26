package pl.aibot;

import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.message.v1.ClientSendMessageEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import pl.aibot.core.BotController;
import pl.aibot.core.ChatCommands;

/** Punkt wejścia moda: rejestruje zdarzenia Fabric API. */
public class AiBotClient implements ClientModInitializer {
    @Override
    public void onInitializeClient() {
        BotController bot = BotController.INSTANCE;
        bot.config.load();

        // false = wiadomość NIE zostaje wysłana na serwer
        ClientSendMessageEvents.ALLOW_CHAT.register(ChatCommands::allow);

        ClientTickEvents.END_CLIENT_TICK.register(bot::tick);

        // Zdarzenie rozłączenia może przyjść z wątku sieciowego, stąd execute()
        ClientPlayConnectionEvents.DISCONNECT.register((handler, client) ->
                client.execute(() -> bot.disable("rozłączono")));
    }
}
