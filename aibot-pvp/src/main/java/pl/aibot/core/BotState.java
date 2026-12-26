package pl.aibot.core;

/** Stany maszyny. Kolejność deklaracji = priorytet (od najwyższego). */
public enum BotState {
    PRZETRWANIE,
    MIKSTURA,
    JEDZENIE,
    OBRONA,
    WALKA,
    KOPANIE,
    AUTO,
    PODAZANIE,
    BEZCZYNNY
}
