package pl.aibot.core;

/** Jedno zachowanie bota, czyli jeden stan maszyny stanów. */
public interface Behavior {
    BotState state();

    /** Czy to zachowanie chce teraz przejąć sterowanie? */
    boolean canRun(BotController bot);

    /** Wywoływane co tick, gdy zachowanie jest aktywne. */
    void tick(BotController bot);

    /** Sprzątanie przy oddaniu sterowania lub wyłączeniu bota. */
    default void stop(BotController bot) {}

    /** Nowy świat (np. kolejna arena): zapomnij czasy i cele z poprzedniego. */
    default void newWorld() {}
}
