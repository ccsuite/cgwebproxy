# cgw

A command line tool and a small Windows card for your own ChatGPT account: generate images (with an optional reference image, or continuing a chat) and see how much of the daily image quota is left.

Beta. Windows only. Unofficial: not affiliated with or endorsed by OpenAI. It drives the ChatGPT web service with your own logged-in session, which OpenAI's terms may not allow; the service can change and break it at any time, and the risk to your account is yours.

![the quota card, with invented demo accounts](docs/screenshots/card-ALL.png)

## Install

In cmd or PowerShell:

    curl.exe -fLo cgw.exe https://github.com/ccsuite/cgwebproxy/releases/download/v0.1.0-beta.1/cgw.exe
    .\cgw.exe install

Add `--start-at-login` to start the taskbar card when you sign in. Update with `cgw update`. It runs on Java 25 or newer.

## First use

`cgw login` reads the session cookies once from a logged-in browser tab, through [cdpgate](https://github.com/cdpai/gate), which must be installed and running. After that no browser is needed.

    cgw login --code ME --profile <cdpgate profile>
    cgw accounts
    cgw gen "a paper boat on a pond" --ref photo.png
    cgw widget --taskbar

`cgw --help` and `cgw <command> --help` list the options. `cgw serve` offers a local HTTP API on 127.0.0.1.

Text chat costs no image quota:

    cgw chat "Explain tides in one sentence."
    cgw chat --keep "Remember the word pineapple."     # prints "chat <id>" on stderr
    cgw chat --chat <id> "What was the word?"

A new chat is deleted on ChatGPT right after the answer, so throwaway questions do not fill your history. A deleted chat cannot be continued: use `--keep` for a chat you want to continue. The same is available as `POST /v1/chat/completions` on `cgw serve` (OpenAI-shaped, text only). Add `"chat_id"` to continue a chat (then send only the new message) and `"keep": true` to keep a new one; the reply carries `conversation_id`.

## What it keeps, and where

Everything is under `~/ccsuite/cgwebproxy`. The files in `accounts` hold your session cookies in plain text: anyone who can read them can use your account, so never share or commit them.

The local API of `cgw serve` has no password: while it runs, other programs on the machine, and possibly web pages open in your browser, can reach it, spend your quota and ask your account questions. Run it only when you need it.

The taskbar card uses the Windows 10 style taskbar toolbar band. Stock Windows 11 has no such band, so there the card floats.

## Build

Needs JDK 25 and Maven. The shared taskbar module comes from [ccsuite/ccsuite](https://github.com/ccsuite/ccsuite) and must be installed first:

    git clone https://github.com/ccsuite/ccsuite
    mvn -f ccsuite/pom.xml -pl taskbarslot install
    mvn -Djrexe -Djr.installDir=<a folder on PATH> verify

## Licence

Apache License 2.0.
