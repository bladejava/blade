package dev.bladejava.cli;

import java.io.IOException;
import java.util.Arrays;

/** The blade command. */
final class Main {
    private static final String USAGE = """
            blade new <name> [--api]       Create a new Blade project
            blade run                      In a Maven project: start Postgres and the program, and restart it on save
            blade check                    Compile Java and web, and run all tests
            blade db [--sql <sql>|reset]   Open psql (or run SQL), or reset the local database
            blade replay <job-id>          Inspect a job and generate a JUnit 5 replay test
            blade build [--file]           Build a standalone runtime bundle (or single executable with --file)
            blade fetch                    Download what blade build needs, before the code is there (for Docker)
            blade client <file> [--react]  Generate typed blade.ts from Java actions
            blade npm <arguments>          Run npm in web/, such as blade npm install zod
            blade mcp                      Bridge stdio JSON-RPC to the local running /mcp endpoint
            blade docs [page|--find <w>]   List, read, or search offline docs
            blade --version                Print the Blade version
            blade --help                   Print this usage summary
            """;

    private Main() {}

    static void main(String[] args) throws IOException, InterruptedException {
        if (args.length == 0) exit(USAGE);
        if (args.length == 1 && (args[0].equals("--version") || args[0].equals("-v"))) {
            var version = Main.class.getPackage().getImplementationVersion();
            IO.println("blade " + (version == null || version.isBlank() ? "dev" : version));
            return;
        }
        if (args.length == 1 && (args[0].equals("--help") || args[0].equals("-h"))) {
            IO.println(USAGE.stripTrailing());
            return;
        }
        // A proxy that wants a password gets it also for https, as with curl.
        System.setProperty("jdk.http.auth.tunneling.disabledSchemes", "");
        var rest = Arrays.copyOfRange(args, 1, args.length);
        try {
            int status = switch (args[0]) {
                case "new" -> {
                    New.run(rest);
                    yield 0;
                }
                case "run" -> {
                    if (rest.length != 0) exit(USAGE);
                    new Runner(new Project()).run();
                    yield 0;
                }
                case "check" -> Check.run(rest);
                case "db" -> Db.run(rest);
                case "replay" -> Replay.run(rest);
                case "build" -> {
                    Build.run(rest);
                    yield 0;
                }
                case "fetch" -> {
                    if (rest.length != 0) exit(USAGE);
                    Build.fetch();
                    yield 0;
                }
                case "client" -> Client.run(rest);
                case "npm" -> Web.npm(rest);
                case "mcp" -> Mcp.run(rest);
                case "docs" -> {
                    Docs.run(rest);
                    yield 0;
                }
                default -> {
                    exit(USAGE);
                    yield 1;
                }
            };
            if (status != 0) System.exit(status);
        } catch (Failure e) {
            exit(e.getMessage());
        }
    }

    /** A mistake the user can fix; the message is all they need to see. */
    static final class Failure extends RuntimeException {
        Failure(String message) {
            super(message);
        }
    }

    private static void exit(String message) {
        System.err.println(message.stripTrailing());
        System.exit(1);
    }
}
