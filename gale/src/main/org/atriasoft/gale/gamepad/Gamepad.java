package org.atriasoft.gale.gamepad;

/**
 * A plugged gamepad, as the application sees it.
 * @param id its number, given at its plugging and never given again to another gamepad while the application runs (the
 *     same pad unplugged and plugged back gets a new one)
 * @param slot the smallest place free when it was plugged, from 0: the slot of an unplugged pad goes to the next one
 *     plugged, so that "player 2" keeps its place when its pad is replaced
 * @param name the name the system gives the pad ("" when it gives none)
 */
public record Gamepad(int id, int slot, String name) {
}
