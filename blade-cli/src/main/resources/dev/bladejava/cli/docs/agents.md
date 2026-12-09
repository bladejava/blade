# Working with coding agents

Claude Code, Codex and Gemini are connected when they open the project, and the docs are on the computer.

## Open the project in your agent

Open your agent in the project directory and say what you want. `blade new` has already written its settings; the agent asks once whether it may use the running program.

## The docs are local

No model was trained on this version of Blade. Read before you write:

```sh
./blade docs
./blade docs login
./blade docs --find refund
```

The first lists all pages with one line each, the second prints one page, the third searches. They belong to the installed version and work without a network.

## Development workflow

1. Read the guide for the feature.
2. Write the SQL file, the method, then the page.
3. Run `./blade check`. Each mistake comes with its file, line, fix and docs page.
4. It is done when `./blade check` passes. Show the person its list of sentences, one for each [test](tests.md), and the pictures in `data/check/`.

## What the agent can do in the running program

It acts as the first admin. It can call your methods, and read logs, errors and jobs.

## Limits

- An agent cannot answer a question that a job asks a person.
- An agent cannot change settings. It says which form on `/blade` to open, so keys do not pass through a chat.

## Next steps

- [MCP server](mcp.md)
- [Startup checks](startup-checks.md)
- [CLI](cli.md)
