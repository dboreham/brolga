# Endorsements of machine accounts

One pair of files for each machine account that contributes: `<bot login>.txt`, the endorsement, and `<bot login>.txt.sig`, its owner's signature over it. `CONTRIBUTING.md` ("Agents and accounts") has the rule, and the head of `scripts/guards/bot_endorsement.py` has the form of the text and the commands.

```
python3 scripts/guards/bot_endorsement.py template <bot> <owner> > docs/contributors/<bot>.txt
ssh-keygen -Y sign -n brolga-bot-endorsement -f <the owner's signing key> docs/contributors/<bot>.txt
python3 scripts/guards/bot_endorsement.py check <bot>
```

The owner runs the second command, with a key that no agent on their machines can use: one that needs a touch or a passphrase each time. A key that sits unlocked in an ssh-agent can be used by any agent running as that user, and an endorsement signed with it proves less.

`withdrawn` lists endorsements that were taken back, one `<bot id> <YYYY-MM-DD>` a line. An endorsement of that id with that date or an earlier one no longer holds, even if its files are put back.
