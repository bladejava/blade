# API tokens and MCP auth

Programs use a token. People connect Claude or ChatGPT by pasting your address and clicking Allow.

## Create a Bearer token for API clients

A user makes it on `/blade`. Then:

```sh
curl https://studio.example.com/api/bookings/slots -H "Authorization: Bearer $TOKEN"
```

## Authorize MCP clients with OAuth 2.1

People paste the address of your product, sign in and click Allow. Blade is its own OAuth 2.1 server, so there is nothing to set up. The page with Allow shows the domain the answer goes to.

The account page lists the programs a user has allowed.

## What a token can do

It calls your methods as that user, with that user’s rights.

## Limits

- A token cannot answer questions, settle stuck jobs, open `/blade`, change settings or the account, or make another token.
- When an admin blocks a user, sessions and tokens end at once.

## Next steps

- [MCP server](mcp.md)
- [Login and sessions](login.md)
- [HTTP API](http-api.md)
