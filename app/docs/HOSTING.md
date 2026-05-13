# MedOS — Tester Hosting Runbook

End-to-end instructions for deploying MedOS to a free Oracle Cloud VM, gated
by a shared access code, accessible to testers at a stable HTTPS URL through
Tailscale Funnel.

> **What this gets you**: a public URL like `https://medos-vm.<tailnet>.ts.net`
> that anyone can visit, lands on a `/login` page asking for an access code +
> display name, and once authenticated drops the visitor into MedOS with their
> own per-user QBank progress.
>
> **Recurring cost**: $0 (assuming the VM stays within the Always-Free limits).

---

## 0. Before you start

You'll need:

- **An Oracle Cloud account** with payment method verified (Always Free is free
  but Oracle requires a card on file to detect abuse).
- **A Tailscale account** (Personal plan is free forever for non-commercial use).
- **This PC + ssh client** — Windows 10/11 has OpenSSH built in. Git for Windows
  installs `rsync` at `C:\Program Files\Git\usr\bin\rsync.exe`; add that dir to
  `PATH` if needed.
- **An ssh keypair**. If you don't have one:
  ```powershell
  ssh-keygen -t ed25519 -C "medos-deploy" -f $HOME\.ssh\id_ed25519
  ```
  Keep the private key on this PC; you'll paste the public key into OCI in step 1.

---

## 1. Provision the OCI VM

1. Sign in to <https://cloud.oracle.com>.
2. **Region**: pick one with reliable A1 capacity — `us-ashburn-1` and
   `us-phoenix-1` are the most consistent. Sydney/Tokyo often refuse to launch
   ARM VMs during peak.
3. **Create a new Compute Instance**:
   - Name: `medos-vm`
   - Image: **Canonical Ubuntu 24.04** (ARM build)
   - Shape: **Ampere · VM.Standard.A1.Flex**
   - OCPUs: **4**, Memory: **24 GB** (the Always-Free maximum)
   - Boot volume: **100 GB**
   - Networking: leave the default VCN, assign a **public IPv4** (we'll firewall
     it down to ssh-only, but we need it to bootstrap)
   - SSH keys: paste `~/.ssh/id_ed25519.pub` contents
4. **Attach a second block volume** for /data:
   - Storage → Block Volumes → Create Block Volume, size **100 GB**, attach to
     `medos-vm` as paravirtualized.
   - SSH into the VM and format/mount it:
     ```bash
     ssh ubuntu@<public-ip>
     lsblk                                            # find the new device, usually /dev/sdb
     sudo mkfs.ext4 -L medos-data /dev/sdb
     sudo mkdir -p /data
     echo 'LABEL=medos-data  /data  ext4  defaults,noatime  0  2' | sudo tee -a /etc/fstab
     sudo mount -a
     df -h /data                                      # expect ~100G available
     ```

> **A1 capacity tip**: if "Create instance" returns "Out of capacity, try again
> later," wait an hour or use the OCI Cloud Shell loop:
> `while ! oci compute instance launch …; do sleep 300; done`. It clears within
> 24 hours in most regions.

---

## 2. Provision the VM software stack

SSH in and run the one-shot script — it installs Docker, Tailscale, configures
the firewall, and creates `/data` with the right ownership.

```bash
# On the VM
sudo apt-get update && sudo apt-get install -y git
git clone https://github.com/sarangdoctor/Living-Book.git ~/medos
sudo bash ~/medos/app/infra/setup-vm.sh
```

> Read the closing summary from `setup-vm.sh` — it prints the exact next
> commands. The rest of this doc mirrors those steps with more context.

Log out and back in (so the `docker` group membership takes effect):

```bash
exit
ssh ubuntu@<public-ip>
docker ps             # should work without sudo and show no containers yet
```

---

## 3. Join Tailscale and bring up Funnel

```bash
# On the VM
sudo tailscale up --ssh --accept-routes
```

A URL prints. Open it in any browser logged into your Tailscale account.
Approve the device — name it `medos-vm` if asked.

Confirm it's connected and note the MagicDNS name:

```bash
tailscale status
# example output:
#   100.x.y.z   medos-vm    you@      linux  -
```

The full Funnel URL will be `https://medos-vm.<your-tailnet>.ts.net`. We'll
turn Funnel on after the stack is running, in step 6.

---

## 4. Configure the stack

```bash
# On the VM
cd ~/medos/app/infra
cp .env.production.example .env.production
chmod 600 .env.production

# Generate a strong session secret right into the file:
sed -i "s|^MEDOS_SESSION_SECRET=.*|MEDOS_SESSION_SECRET=$(openssl rand -base64 48 | tr -d '\n')|" .env.production

# Pick an access code you'll DM testers — anything you can remember:
$EDITOR .env.production
# Set MEDOS_ACCESS_CODE=… (avoid commas/quotes, anything else is fine)
```

`deploy.sh` will refuse to start if either of those still looks like the
placeholder default — that's the safety net.

---

## 5. Sync data from your PC

Back on your Windows PC, run the sync script. **The first sync is ~20 GB and
will take hours** on residential upload; it's resumable, so you can `Ctrl-C`
and re-run if needed.

```powershell
# On your PC
cd D:\MedOS\app
pwsh infra\sync-data.ps1 -VmHost medos-vm.<tailnet>.ts.net
```

The script syncs:

- The entire `D:\MedOS\data\` tree → `/data/` on the VM
  (books, AMBOSS, UpToDate, UWorld, Lexi, faiss, glossary, drug reference, …)
- The Anki collection from `%APPDATA%\Anki2\User 1\collection.anki2` →
  `/data/anki/collection.anki2`

Excluded automatically: `.wal`, `.shm`, `.tmp`, `__pycache__`, `_thumbs/`.

Add `-DryRun` to see what would be copied. Add `-AnkiOnly` for a quick
Anki-only refresh between full syncs.

---

## 6. Build, start, expose

Back on the VM:

```bash
cd ~/medos
bash app/infra/deploy.sh
```

The first build takes **15–25 minutes** because PyTorch + sentence-transformers
+ faiss are large. Subsequent builds are ~30 s thanks to Docker layer caching.

Once `docker compose ps` shows all three services `running (healthy)`, turn on
Funnel:

```bash
sudo tailscale serve --bg --https=443 http://127.0.0.1:80
sudo tailscale funnel --bg 443
tailscale funnel status
# should show:  https://medos-vm.<tailnet>.ts.net  → http://127.0.0.1:80
```

Visit that URL from your phone on cellular (a network that isn't on your
tailnet) — you should be redirected to the `/login` page.

---

## 7. Distribute the URL + access code

DM each tester:
- The full URL (`https://medos-vm.<tailnet>.ts.net`)
- The access code from `MEDOS_ACCESS_CODE`
- A line about picking a display name they'll remember (their QBank progress
  is tied to it)

That's it. They visit the URL, type the code + a name, and they're in.

---

## Day-2 operations

### Pushing an update from the PC

```bash
# On your PC
git push                              # push to GitHub
ssh ubuntu@medos-vm.<tailnet>.ts.net  # then on the VM:
bash ~/medos/app/infra/deploy.sh      # pulls + rebuilds + restarts
```

### Syncing fresh data (new books, updated anki)

```powershell
# PC
pwsh D:\MedOS\app\infra\sync-data.ps1 -VmHost medos-vm.<tailnet>.ts.net
```

Followed by a backend restart on the VM if anything ingested:

```bash
docker compose -f ~/medos/app/infra/docker-compose.yml --env-file ~/medos/app/infra/.env.production restart backend
```

### Rotating the access code (e.g. tester left the group)

```bash
# VM
$EDITOR ~/medos/app/infra/.env.production
docker compose -f ~/medos/app/infra/docker-compose.yml --env-file ~/medos/app/infra/.env.production restart backend
```

Existing sessions keep working until the cookie expires (30 days). To force
everyone to re-login, also rotate `MEDOS_SESSION_SECRET` — that invalidates
every signed cookie.

### Watching logs

```bash
docker compose -f ~/medos/app/infra/docker-compose.yml logs -f backend
docker compose -f ~/medos/app/infra/docker-compose.yml logs -f frontend
docker compose -f ~/medos/app/infra/docker-compose.yml logs -f nginx
```

### Inspecting per-user QBank state

```bash
sqlite3 /data/qbank_state.sqlite3 \
  "SELECT user_email, COUNT(*) AS sessions FROM qbank_sessions GROUP BY user_email"
```

### Rollback to the previous commit

```bash
# VM
cd ~/medos
git log --oneline -5                  # find the SHA you want
git reset --hard <sha>
bash app/infra/deploy.sh
```

### Tearing it down at the end of the tester window

```bash
# VM
sudo tailscale funnel --https=443 off
sudo tailscale serve reset
docker compose -f ~/medos/app/infra/docker-compose.yml down
# Optional: keep the VM stopped (Always Free remains free even while stopped)
# OCI Console → terminate the instance + detach the block volume for full cleanup.
```

---

## Troubleshooting

| Symptom | Likely cause | Fix |
|---|---|---|
| `docker compose build` OOM-killed on the VM | torch + sentence-transformers compile peaks past 4 GB | Add a 4 GB swapfile: `sudo fallocate -l 4G /swapfile && sudo chmod 600 /swapfile && sudo mkswap /swapfile && sudo swapon /swapfile` |
| Funnel URL returns 502 Bad Gateway | nginx is up but backend isn't healthy yet | `docker compose logs backend` — the boot loaders take ~60 s on first run (faiss vectorstore is large) |
| Tester sees `/login` even after entering valid code | `MEDOS_TRUST_PROXY` is false but you're on HTTPS | Set `MEDOS_TRUST_PROXY=true` in `.env.production`, then `docker compose restart backend`. Cookies need `Secure` when the tester's browser is on HTTPS. |
| Per-user state leaking between testers | A QBank route handler was missed during scoping | Grep: `rg "FROM qbank_(sessions\|progress\|activity)" backend/qbank_reader.py \| rg -v user_email` — should return no matches |
| `tailscale funnel` says "tagged nodes only" | Personal plan: tag the VM with `tag:funnel` in the Tailscale admin console under Access Controls | Add the tag, re-run `tailscale up --advertise-tags=tag:funnel` |
| Backend crashes with `LookupError: KeyError 'NVIDIA_API_KEY'` | RAG init tries to load before checking the env | Leave `NVIDIA_API_KEY=` empty in `.env.production`; `/chat` will be disabled but everything else works |

---

## Cost sanity check

OCI Always Free covers:

- 4 OCPU + 24 GB RAM on Ampere A1 (one or more VMs combined)
- 200 GB block storage total
- 10 TB outbound transfer per month

A 1-month tester window for ~5 friends is well inside all three limits. The
only way to accidentally charge yourself is to provision a *second* paid VM
or exceed 10 TB of outbound (which would require streaming video).

Tailscale Personal: free forever for non-commercial use, 100 devices, Funnel
included.

Total: **$0/month** if you stay within the Always-Free shape.
