![ResourceChest Banner](https://voiid-studios.github.io/stuff/assets/project/ResourceChest/banner.gif)

<p align="center" style="text-align: center;">
  <a href="https://ko-fi.com/maxxvoiid/donate"><img src="https://voiid-studios.github.io/stuff/assets/buttons/misc/support_kofi/cozy.svg" alt="Support us on Ko-fi" style="margin: 5px 10px;"></a>
  <a href="https://modrinth.com/plugin/resourcechest"><img src="https://voiid-studios.github.io/stuff/assets/buttons/available/modrinth/cozy.svg" alt="Download on Modrinth" style="margin: 5px 10px;"></a>
  <br><a href="https://github.com/Voiid-Studios/stuff/blob/main/licenses/VoiidStudiosPublicLicense.md"><img src="https://voiid-studios.github.io/stuff/assets/buttons/license/vspl_compact.svg" alt="View the Voiid Studios Public License" style="margin: 5px 10px;"></a>
  <a href="https://github.com/Voiid-Studios/resourcechest/issues/new/choose"><img src="https://voiid-studios.github.io/stuff/assets/buttons/misc/report_bugs/compact.svg" alt="Report Bugs on GitHub" style="margin: 5px 10px;"></a>
  <a href="https://github.com/Voiid-Studios/resourcechest"><img src="https://voiid-studios.github.io/stuff/assets/buttons/available/github/mini.svg" alt="View Source Code on GitHub" style="margin: 5px 10px;"></a>
</p>

![Divider](https://voiid-studios.github.io/stuff/assets/project/ResourceChest/divider.png)

## ⚠️ ResourceChest requires these dependencies!

<p align="center" style="text-align: center;">
  <a href="https://modrinth.com/plugin/tsunamilib"><img src="https://voiid-studios.github.io/stuff/assets/buttons/require/tl/cozy.svg" alt="Download dependency TsunamiLib" style="margin: 5px 10px;"></a>
  <a href="https://modrinth.com/plugin/packetevents"><img src="https://voiid-studios.github.io/stuff/assets/buttons/require/external/cozy_packetevents.svg" alt="Download dependency PacketEvents" style="margin: 5px 10px;"></a>
</p>

![Divider](https://voiid-studios.github.io/stuff/assets/project/ResourceChest/divider.png)

## ❓ What is ResourceChest?

ResourceChest (RC) is a plugin that automatically sends players the right server resource packs for their client version when they join. Use it to serve different versions of the same pack, or layer a base pack with extras like custom sounds and UI textures.

You can use direct download links, host ZIP files directly from your Minecraft server, or combine both in the same configuration!

![Divider](https://voiid-studios.github.io/stuff/assets/project/ResourceChest/divider.png)

## 🤔 Why use ResourceChest?

Many resource pack management plugins charge for features like hosting packs or sending different versions to different players. We think every server should have access to those basics, regardless of budget. That's why ResourceChest is 100% free.

ResourceChest works with resource packs that are already packaged as ZIP files. Build and export your pack separately, then let ResourceChest host it, choose the right variant for each player, and deliver it. If you already use ItemsAdder to generate a pack, ResourceChest can serve the ZIP it produces.

Curious how ResourceChest works under the hood? Anyone is welcome to see how it selects, hosts, and delivers packs by exploring the [ResourceChest source code on GitHub](https://github.com/Voiid-Studios/resourcechest).

![Divider](https://voiid-studios.github.io/stuff/assets/project/ResourceChest/divider.png)

## ✨ Features

- 🎯 **Version-based delivery** — Define multiple variants of a pack using Minecraft version or protocol rules. ResourceChest picks the first matching variant for each player.
- 📚 **Pack stacking** — Send multiple packs when both the server and the client use Minecraft 1.20.3 or newer. The last compatible pack in `apply` has the highest priority. On older versions, ResourceChest sends only that pack.
- 📦 **Built-in hosting** — Serve local ZIP files over HTTP using the same TCP port as your Minecraft server, or link to packs hosted on a CDN or web server.
- 🔄 **Configurable retries** — Choose when to retry failed deliveries and how to handle declined packs, prompt timeouts, and exhausted retries.
- 🛡️ **Player protection while loading** — Temporarily restrict movement, teleporting, or commands while a pack is being applied.
- 🌐 **Customizable player messages** — Edit loading titles, kick messages, and the acceptance prompt with MiniMessage. Show messages in each player's Minecraft language when a matching translation is available.

![Divider](https://voiid-studios.github.io/stuff/assets/project/ResourceChest/divider.png)

## 📋 Requirements

- **Minecraft version:** `1.8.8` or later. However, we recommend using it with version `1.20.3` or later to have access to all features!
- **Server software:** Spigot, Paper or forks (CraftBukkit and Folia are NOT supported!)
- **Required dependencies:** [TsunamiLib](https://modrinth.com/plugin/tsunamilib) & [PacketEvents](https://modrinth.com/plugin/packetevents)

![Divider](https://voiid-studios.github.io/stuff/assets/project/ResourceChest/divider.png)

## 🚀 Installation

1. Place the ResourceChest, TsunamiLib, and PacketEvents `.jar` files in your server's `plugins/` folder.
2. Start the server to generate `plugins/ResourceChest/config.yml`.
3. Add a pack under `Resource_Packs.list` and put its name in `Resource_Packs.apply`. Use `url` for a direct ZIP download link, or enable `Config.self_host.enabled` and use `file` for a local ZIP.
4. Run `/rc reload`. If you're using external URLs, run `/rc generate_hashes all` to save their SHA-1 hashes. ResourceChest calculates local pack hashes when it loads the configuration.
5. Join with a matching client, or use `/rc resend <player>` to test delivery for someone who's already online.
6. See the magic of ResourceChest in action in just a few minutes! ❤️

If ResourceChest delivers a pack you also configured in `server.properties`, clear that file's `resource-pack` setting to avoid sending the same pack twice.

![Divider](https://voiid-studios.github.io/stuff/assets/project/ResourceChest/divider.png)

## 📖 Commands

Use `/rc` (alias `/resourcechest`)
- `/rc help` — Show available commands
- `/rc reload` — Reload the configuration and language files
- `/rc resend <player|*>` — Resend the configured packs to one online player or everyone online
- `/rc generate_hashes <all|pack>` — Generate and save SHA-1 hashes for all packs or one named pack

![Divider](https://voiid-studios.github.io/stuff/assets/project/ResourceChest/divider.png)

## ⚡ fastStats
<a href="https://faststats.dev/project/resourcechest/dashboards/stats"><img src="https://faststats.dev/embed/b5576aa1-e321-467c-8e57-a8bde83cbc25.svg?w=960&h=340&theme=dark" alt="Servers & Players"></a>