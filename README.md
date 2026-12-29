# Create: Datacenters

An addon for **Create 6.0.10** (Minecraft 1.21.1, NeoForge 21.1.219+) that adds 42U server racks,
modular servers assembled from real components, an ISP/BGP network simulation and **DCOS** — a
server-side Linux-like terminal with persistent per-device filesystems and full Python 3 and Lua 5.2
interpreters.

Current version: **0.1.5**.

## Features

- **42U server rack** — two blocks tall, 42U internal grid (6 server slots of 7U), detailed model
  (frame, perforated sides, rear panel, cable bus, LEDs) and a mesh door that opens/closes with RMB.
- **Custom server assembly** — an open chassis accepts components one by one: SP5 server motherboard
  with socket, VRM heatsinks, chipset, 8 DIMM slots, 8 PCIe 5.0 x16 slots, M.2 heatsink and power
  connectors; **AMD EPYC 9754 (128 cores)**; SP5 cooler; up to **8 × 64 GB ECC DDR5 RDIMMs**
  (512 GB total); up to **8 × NVIDIA H100 NVL 94 GB** GPUs; up to **2 × 1600 W hot-swap PSUs**;
  up to 2 NVMe SSDs. When the minimum build is complete (motherboard, CPU, cooler, at least one RAM
  module and one PSU), RMB with an empty hand closes the lid. Closed servers can be picked up with
  Shift+RMB, mounted into racks, extracted from racks and placed back as blocks — all components
  are stored in block-entity NBT / item custom data and survive world saves.
- **Desktop PC** — a **Fractal Design North ATX** tower that accepts its own PC components (separate
  from server parts): **ASUS ROG STRIX Z790-E GAMING WIFI** motherboard, **Intel Core i9-14900K**
  CPU, **Noctua NH-D15 chromax.black** cooler, up to 4 × **Corsair Vengeance DDR5-6000 32GB**
  modules, up to 3 PCIe x16 GPUs total — **NVIDIA GeForce RTX 4090 Founders Edition** and
  **NVIDIA H100 NVL 94GB with a custom air-cooling shroud** (crafted from the server H100; it has no
  video outputs, so an RTX 4090 is still needed for display output), **Corsair RM1000x SHIFT 1000W** PSU and
  up to 2 × **Samsung 990 PRO 2TB** NVMe SSDs. On an assembled PC, RMB the front toggles power,
  RMB a side face opens the side panel and Shift+RMB picks it up. Connect an **ASUS ROG Swift
  PG27AQDM OLED** monitor with an **HDMI 2.1 cable** (64 blocks per segment, cable holders work,
  cutters return the cable) and connect a **Keychron Q1 Pro** keyboard to the PC with a **USB cable**
  (32 blocks per segment); the PC needs power from a generator or panel output via a power cable on
  its rear power input. RMB the powered-on monitor or the keyboard opens the PC's DCOS terminal. The PC also
  has a LAN port like the laptop, and its DCOS hardware profile reflects the installed parts. The desktop RTX 4090 card can also be installed into an open server
  chassis, sharing the server's 8 PCIe x16 slots with the H100 NVL cards.
- **Power** — the kinetic generator only couples to a Create kinetic block on its shaft ends (4×4 px shaft centred like a Create shaft; its BER rotates at the adjacent RPM); the Energy Converter accepts FE (including from Create: Electro Energetics' Converter in load mode, or any FE storage) or draws power directly from Create: Electro Energetics wires through the two +/− posts on its top face, and supplies racks/PCs/panels through a power cable.
- **Networking & ISP** — LAN cables (router / rack switch / 1U switch / server / laptop), **router WiFi**
  (64-block radius, WPA2 password stored as an Argon2id hash, owner/trusted-player router settings GUI;
  laptop/PC shell: `wifi scan`, `wifi connect <ssid> <password>`, `wifi status`, `wifi disconnect`, and
  `ifconfig` shows `wlan0` when connected), fiber
  (Core ↔ Core eBGP, Core ↔ Edge ↔ OLT ↔ ONT), rack power from a kinetic Create generator,
  RIR registry terminal (ASN + IPv4 prefixes, owner-locked deletion), 2U ISP devices
  (Core Router, Edge Router/BNG, OLT) and a 1U 8-port Ethernet switch.
- **Managed switches & VLANs** — desktop and 19" 1U managed 8-port switches; RMB opens a VLAN
  screen where named VLANs are created and ports 1–8 are assigned (e.g. `devices1: 2,5`,
  `things0: 6,7`). Unassigned ports stay in the default group; traffic passes only between ports in
  the same VLAN and different VLANs are isolated unless cabled separately to the router. OLT fiber
  ports have per-port speed limits in Mbps (`-1` unlimited, `0` disabled, positive value = cap, also throttles dcllm model downloads;
  disabled ports drop their link). Added the **APC NetShelter SX 42U** rack without a built-in switch.
- **Simplified BGP** — fiber between Core Routers establishes an eBGP session; routers advertise
  their registered prefixes with AS-path loop prevention and transit support. Core routers can
  announce a default route (`Internet transit`), enabling real HTTP/DNS/ping from DCOS in connected
  networks. Edge pools and shared CGNAT IPs are validated against the Core BGP table. RIR rejects
  `0.0.0.0/…` and `/0` prefixes (including supernets covering the whole Internet) as well as
  special-use / non-public ranges (private, loopback, link-local, CGNAT, multicast, documentation,
  etc.); legacy entries with such prefixes are automatically disabled when the registry loads.
- **Configuration GUIs (RMB)** — server (owner, trusted players, public access, power,
  hardware list, SSH root password hashed with Argon2id), router (LAN subnet, discovered LAN
  devices, WAN → LAN port forwards), Core router (ASN/prefix, BGP peers, RIB, transit toggle),
  Edge router, OLT, switches, RIR terminal.
- **DCOS terminal** — server-side BusyBox-like shell with filesystem, `nano`/`vi` editor, pipes,
  redirects, background jobs (`&`), process management (`ps`, `top`, `jobs`, `kill`, `killall`,
  `sleep`), real `curl` via Java `HttpClient`, `ping`/`nslookup`, and SSH with password
  authentication. `/proc/cpuinfo`, `/proc/meminfo`, `/proc/uptime`, `free`, `top`, `lspci`, `dmesg`
  and `df` are generated from the actually installed hardware components.
- **dcllm (LLM runtime)** — `dcllm run <owner/model>` downloads a Hugging Face safetensors model
  into the device's DCOS filesystem (`/root/.cache/dcllm/<owner>/<model>`, active weights only),
  validates its parameter count against `[llm] maxModelSizeB` in the server config (default `1.0` =
  1B), and runs real local inference in an interactive chat: `/clear` resets the context, `/exit`
  closes the chat. `dcllm list` lists cached models and `dcllm clean` removes them. The engine
  supports LlamaForCausalLM (Llama/Mistral/Gemma/Gemma2/Phi3-style stacks), Qwen2ForCausalLM,
  Qwen3ForCausalLM, GPT2LMHeadModel and petuh-mythos: BF16/F16/F32 safetensors (single or sharded),
  RoPE/scaling, GQA, SwiGLU/GeGLU, qk-norm, ChatML/Llama-3 templates, BPE/Unigram tokenizers from
  `tokenizer.json`. Examples: `dcllm run Qwen/Qwen2.5-0.5B-Instruct`, `dcllm run RaspizdAI/petuh-mythos`.
- **Built-in interpreters** — `python3`/`python` (a self-contained Python 3.12-compatible lexer,
  parser and runtime: classes/inheritance, decorators, generators, exceptions, comprehensions,
  f-strings, slices, `*args/**kwargs`, properties, static/class methods; modules `sys`, `os`,
  `os.path`, `math`, `random`, `time`, `datetime`, `json`, `re`, `collections`, `itertools`,
  `functools`, `copy`, `hashlib`, `base64`, `platform`, `shutil`, `statistics`, `io`, `typing`;
  interactive `>>>` REPL and `input()`) and `lua` (Lua 5.2 on LuaJ with base/string/table/math/
  bit32/coroutine plus `io`/`os`/`package`/`require`/`loadfile`/`dofile` backed by the DCOS
  filesystem, `arg`, `-e`/`-l` and interactive `>` REPL). Supports `-c`, `-m`, file scripts, pipes,
  redirection and background execution.
- **Shared terminal & persistent processes** — a laptop terminal session lives on the server.
  Closing the terminal (ESC) only detaches the player; reopening restores the exact screen,
  processes, SSH session (and everything running inside SSH) and live interpreters. All processes
  reset only when the laptop lid is closed (Shift+RMB) or the block is destroyed. If multiple
  players open the same laptop they share one synchronized screen and can all type into it
  (including login, SSH password prompt, REPL and editor).
- **Per-device filesystems** — every laptop (keyed by dimension + block position) and every
  assembled server (keyed by a persistent device UUID stored in `ServerData`) has its own DCOS
  filesystem. Files are persisted on the server in the world folder:
  `<world>/create_datacenters/fs/<device-id>.dat`. All SSH sessions to the same server share the
  same server filesystem, and changes are saved on every mutation.
- **Hidden server resource budget** — a server-side config controls the simulated host resources
  shared by all powered-on servers. It is never shown in player GUIs or tooltips, and players can
  still build/install 128-core CPUs and 512 GB RAM. The default limits are **4096 MB RAM** and
  **2 CPU cores**. If the total consumption exceeds a limit, the server that caused the exceed is
  powered off first; if the total is still over the limit, the "fattest" servers are powered off
  one by one until the total fits.
- **RIR registry with ownership** — an ASN belongs to the player that registered it. Only the owner
  can delete it and free the ASN/prefix; attempts by other players are rejected. Legacy entries
  without an owner can only be removed by a server operator.
- **Cable holders & cutters** — cable holders route cables through waypoints (works for LAN,
  fiber and power cables) with no limit on the number of holders. The **Fillable Cable Holder** is a
  full-block copycat holder: RMB with any block (not cables/components) copies its texture, Shift+RMB
  clears it, and clicking with a cable routes through it; its default skin is a neutral copycat-style
  texture. Only LAN cables have a length
  limit: at most 100 blocks per segment, and each holder starts a new segment with a fresh 100-block
  limit. Fiber and power cables have no length limit. Cable cutters (RMB on a visible cable or port)
  remove a cable and return it as an item.
- **SSH reachability without distance limits** — SSH works over the simulated network only:
  same-LAN access through a cabled router/switch chain, or public IP + WAN port forward targeting
  LAN port 22. Within the same provider ASN no BGP route is required; between different ASNs a BGP
  route between Core Routers is required. There is no physical distance limit while the network
  path exists.
- Crafting recipes for all items on vanilla ingredients, a creative tab, and `en_us` / `ru_ru`
  localizations.

## Requirements

| | |
|---|---|
| Minecraft | 1.21.1 |
| NeoForge | 21.1.219+ |
| Create | 6.0.10 |
| Java | 21 |

Create is declared as a required dependency in `neoforge.mods.toml`. The addon uses Create's
kinetic network at runtime: the rack power generator reads the rotation speed (RPM) of adjacent
Create kinetic blocks to power server racks.

## Building

```bash
./gradlew build
# output: build/libs/create_datacenters-0.1.5.jar
```

Development runs (Create 6.0.10, Flywheel, Ponder, Vanillin and Registrate from `libs/dev` are
added to the dev runtime):

```bash
./gradlew runClient
./gradlew runServer            # requires run/eula.txt with eula=true
```

Optional dev client arguments: `-PmcWidth=1280 -PmcHeight=720`,
`-PquickPlayWorld=<world name in run/saves>`.

## How to Play

Crafting: use the "Create: Datacenters" creative tab or a vanilla crafting table (recipes are in
`src/main/resources/data/create_datacenters/recipe`).

1. Place a **server chassis** (`server_chassis`) on the ground.
2. RMB with a component in hand to install it. Install the motherboard first, then the rest;
   the cooler requires a CPU; GPUs, a second PSU and SSDs are optional.
3. Once motherboard, CPU, cooler, at least one RAM module and at least one PSU are installed,
   **RMB with an empty hand closes the lid** (the action bar lists any missing parts).
4. **Shift+RMB** a closed server picks it up as an "Assembled Server" item with all contents.
   Shift+RMB an open chassis disassembles it into the chassis and installed parts.
5. RMB a closed standalone server on its top/side/back (or front opens Server Control, which has an Open lid button) to reopen the lid.
6. Place a **42U rack** (`server_rack`) — it occupies two blocks vertically.
7. **RMB** the rack with an empty hand opens/closes the mesh door.
8. Holding an assembled server, **Shift+RMB** the rack (with the door open) inserts it into the
   targeted slot (or the nearest free slot). The slot number and U range are shown in chat.
9. **Shift+RMB** the rack with an empty hand extracts the server from the targeted slot.
10. Insertion/extraction is refused while the door is closed.

Slots: 42U / 7U = **6 servers per rack**. Breaking the rack drops the rack and all mounted
servers/devices.

## Network, ISP, BGP and DCOS

1. **RIR terminal** (RMB) — provider registry: add a provider (`name`, `ASN`, IPv4 prefix CIDR).
   **Delete ASN** removes the entry and frees the ASN/prefix, but only the player who registered
   it can delete it; other players are rejected.
2. Build a rack with 2U devices (`Shift+RMB` a device at an open rack door): **Core Router**,
   **Edge Router**, **OLT**, optionally a **1U Ethernet switch**. RMB a mounted device opens its GUI.
3. **Core Router**: enter the ASN and prefix registered in RIR; connect a second Core Router with
   fiber (Core fiber ↔ Core fiber) for eBGP peering. The GUI shows peers, the BGP RIB and the
   **Internet transit** switch (transit toward the real Internet, enabled by default; advertised
   to peers as a default route).
4. **Edge Router**: connect it to a Core with fiber; set a subscriber pool (CIDR inside a prefix
   routed via BGP on the Core) and/or a shared IPv4 (CGNAT). Pools outside the BGP table are
   rejected.
5. Connect **OLT** to Edge with fiber, **ONT** to OLT with fiber and to the router WAN port with a
   LAN cable. Connect router LAN ports (4) with LAN cables to servers, laptops, the rack switch or
   1U switches; switches can be chained.
6. **RMB the router** — GUI: LAN subnet, discovered LAN devices (servers are shown as devices,
   including behind rack/1U switches), add/remove WAN → device:LAN-port port forwards. All WAN
   ports are closed by default; forwarding to port 22 is only allowed when the target server has
   an SSH root password set.
7. **RMB a server** (mounted or standalone closed) — GUI: owner, trust list, public access toggle,
   power, hardware summary, SSH root password (Argon2id with random salt; empty + Set clears it).
   Owner, trusted players, or anyone when public access is enabled can control it.
8. **DCOS**: RMB an open laptop opens its terminal. The same screen is shared by all players who
   open that laptop. `ssh root@<server LAN IP>` connects over the same LAN (both devices must be
   connected by cables to the same router/switch chain — physical distance is irrelevant).
   `ssh -p <WAN port> root@<public IP>` uses a router port forward targeting LAN port 22; inside
   one provider (same ASN) no BGP is required, between different ASNs a BGP route is required.
   After the password, the server's DCOS terminal opens with the server's own filesystem.
9. Terminal commands include `curl` (real HTTP/HTTPS requests through `HttpClient` when Internet
   transit is available), `ping`, `nslookup`, `wget`, file commands, pipes/redirects and
   `nano`/`vi`.
10. Scripting: `python script.py [args]`, `python -c "print('hi')"`, `python` (REPL),
    `lua script.lua [args]`, `lua -e "print(1+2)"`, `lua` (REPL). Long-running jobs can be
    backgrounded (`python script.py &`, `sleep 10 &`), inspected with `ps` and terminated with
    `kill PID` / `killall python`; `Ctrl+C` interrupts the current process or REPL. Leaving the
    laptop terminal (ESC) preserves the session and all processes.

## Hidden Server Resource Limit

The server-side config is generated by NeoForge as
`config/create_datacenters-server.toml`:

```toml
[resources]
# Total real RAM budget in MiB for all powered-on servers. Default 4096 (4 GiB); 0 = unlimited.
maxTotalRamMb = 4096
# Total real CPU core budget for all powered-on servers. Default 2 cores; 0 = unlimited.
maxTotalCores = 2
```

Consumption is based only on actually running DCOS scripts (Python/Lua processes, REPL commands
and foreground pipeline commands), measured by their thread allocations/CPU load. Installed
hardware modules never reserve budget: an idle powered-on server consumes 0 even with 512 GB RAM
and a 128-core CPU. The limit is intentionally hidden from players. When the summed consumption
exceeds a limit, the device that caused the overflow is powered off (servers) or its terminal
session reset (laptops); if still over, the devices with the largest real consumption are killed
until it fits. SSH sessions to a powered-off server are closed. Hardware builds remain fully
installable; 0 disables a limit.

## Project Structure

```
src/main/java/com/createdatacenters/
├── CreateDatacenters.java              mod entry point, registers deferred registers & config
├── registry/                           CDBlocks, CDItems, CDBlockEntities, CDCreativeTabs
├── content/
│   ├── HintBlockItem.java              block item with a single tooltip hint line
│   ├── laptop/LaptopBlock.java         laptop block (lid state, opens DCOS screen)
│   ├── rack/                           ServerRackBlock, ServerRackBlockEntity
│   ├── server/                         ServerPart enum, ServerData, PartItem, ServerItem,
│   │                                   ServerBlock, ServerBlockEntity
│   ├── network/                        cables, endpoints, NetworkData/Engine/Gui, BGP routing,
│   │                                   router block/entity/GUI, SSH payloads
│   ├── isp/                            RIR block & registry, ISP device configs, ONT, RackDevices
│   └── power/PowerGeneratorBlock.java  kinetic generator for racks
├── dcos/                               server-side DCOS
│   ├── DcosServerSessions.java         shared per-laptop terminal sessions, SSH stack, editor
│   ├── DcosFsStore.java                per-device persistent filesystems (world/create_datacenters/fs/*.dat)
│   ├── DcosConfig.java                 server config for hidden RAM/core limits
│   ├── ServerResourceManager.java      powered-server accounting and kill logic
│   └── Dcos*Payload.java               screen/input/action sync packets
├── client/
│   ├── CDClientSetup.java              BER registration and client tick session validator
│   ├── ServerBlockRenderer.java        renders installed components in open chassis
│   ├── ServerRackRenderer.java         renders rack servers and mesh door
│   ├── CableRenderer / CablePathCache / CableObstacles / PortHighlightRenderer
│   ├── DcosShell.java                  BusyBox-like DCOS shell (runs server-side)
│   ├── DcosFs.java                     DCOS filesystem model (in-memory + NBT serialization)
│   ├── DcosSessions.java               client-side terminal screen cache
│   ├── DcosProcessManager.java         process/PID/background job table
│   ├── LaptopTerminalScreen.java       thin client terminal screen (renders server snapshots)
│   ├── python/                         built-in Python 3 interpreter
│   ├── lua/DcosLua.java                Lua 5.2 interpreter on LuaJ
│   └── DeviceConfigScreen.java         configuration/control GUIs
└── util/
    ├── HardwareProfile.java            hardware description for /proc, free, lspci, dmesg
    ├── RackLayout.java                 all rack/server dimensions & slot math
    ├── ServerLayout.java               component anchors inside the chassis
    ├── CableRouter.java                cable routing through holders
    ├── Ipv4Util.java                   IPv4/CIDR helpers
    └── Argon2 / Blake2b / PasswordHasher.java
```

Component item models are reused both as inventory icons and for in-chassis rendering: their
geometry is centered at (0.5, 0.5, 0.5) in real block scale, and `ServerBlockRenderer` places them
using anchors from `ServerLayout`.

## Extending

**New server component** — 3 steps:

1. `ServerPart`: add a constant `NEW_PART(maxCount, requiredMin, requires)`.
2. `CDItems`: register a `PartItem` (see `part(ServerPart.X)`).
3. Add the item model, blockstate and an anchor in `ServerLayout.anchor(...)`; if special install
   rules are needed, extend `ServerBlock.installPart`.

**New server logic** (power, heat, compute): `ServerData` already holds the full component set;
add fields/methods there (and to `save()`/`load()`), and consumption in the server tick if needed.

**Rack**: `RackLayout.SERVER_U` / `U_COUNT` define the slot grid (currently 7U × 6 = 42U); the
rack model is defined by the block models and blockstate, door rendering in
`ServerRackRenderer.renderDoor`. Server position inside a slot is `RackLayout.slotBottom(slot)`.

**Create**: the rack power generator reads Create kinetic block rotation speed (RPM) to determine
whether racks receive power; Create is a required mod and is part of the dev runtime.

## License

GNU General Public License v3.0 (GPL-3.0).
