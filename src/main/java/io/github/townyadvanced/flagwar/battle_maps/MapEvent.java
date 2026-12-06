package io.github.townyadvanced.flagwar.battle_maps;

record MapEvent(Kind kind, int x, int z, String player, String killer) {
    enum Kind { CAPTURE, RECLAIM, KILL }
}
