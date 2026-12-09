package dev.bladejava.test.appalpha;

import dev.bladejava.Read;

import static dev.bladejava.Who.EVERYONE;

public class AlphaApp {
    @Read(EVERYONE)
    public String who() {
        return "alpha";
    }
}
