package dev.bladejava.test.appbeta;

import dev.bladejava.Read;

import static dev.bladejava.Who.EVERYONE;

public class BetaApp {
    @Read(EVERYONE)
    public String who() {
        return "beta";
    }
}
