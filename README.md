# Garden Tracker

A small self-hosted app for logging garden harvests, recording daily weather,
and comparing yields year over year. Weigh what you pick, tap it in on your
phone, and see how this season stacks up against the last.

One container, one SQLite file, no accounts, no cloud: it runs on your home
network (a Raspberry Pi, NAS, home server or Proxmox LXC is plenty) and the only
outside service it talks to is the free [Open-Meteo](https://open-meteo.com)
weather API, with no key needed.

<p>
  <img src="docs/screenshots/phone-log.png" alt="Log page on a phone: crop buttons, weight entry, and the season-so-far card" width="260">
  &nbsp;
  <img src="docs/screenshots/analyze.png" alt="Analyze page: season stat tiles, cumulative yield by season, weekly harvest by crop, year-over-year table" width="520">
</p>

![Plantings page: sow and set-out dates, plant counts, yield per plant, days to first pick](docs/screenshots/plantings.png)

<sub>Screenshots use generated demo data.</sub>

## Quick start

With Docker:

```bash
git clone https://github.com/rodavok/garden_tracker && cd garden_tracker
docker compose up -d --build
```

Open **http://localhost:8000** (or `http://<server-ip>:8000` from your phone),
search for your town when it asks for a location, and start logging. Weather
history from January 1 last year fills in by itself in the background.

Other ways to run it: [plain Python](#run-locally), a
[Proxmox LXC with systemd](#deploy-to-a-proxmox-lxc) that answers at
`http://garden.local`, and a [Home Assistant](#home-assistant) package for
sensors and pick reminders. Already tracking harvests in a spreadsheet? Export
it as CSV with `Date`, `Crop` and `Weight (g)` columns and import it from
Settings.

## What it does

- **Log** — phone-first harvest entry: tap a crop, punch the weight on a big
  keypad (touch screens; a normal input with a mouse), Save. Shows the crop's
  typical pick and warns when a weight looks like a unit slip. Saves and deletes
  show an Undo toast instead of a confirm dialog. "Repeat" copies the previous
  entry's crop/variety/planting.
- **Season so far** (on the Log page) — season total vs last year *by the same
  date*, last 7 days, today, and per-crop bars with days since the last pick.
  Crops overdue against their usual picking interval are flagged "check".
- **Harvests** — day-grouped list with season/crop filters, search, edit/delete, CSV
  export, and CSV import (`Date, Crop, Weight (g)`, plus optional `Variety` and `Notes`).
- **Weather** — one row per day: high, low, rain, sunshine, harvest total, notes.
  Fetched automatically from [Open-Meteo](https://open-meteo.com) (free, no key)
  every morning; a one-time backfill fills history. Tap a day to correct values
  or add a note ("frost", "hail"); edited days are marked *manual* and never
  overwritten.
- **Plantings** — sow date, set-out date, plant count, location. Harvests linked
  to a planting give yield per plant and days-to-first-harvest.
- **Analyze** — per-season stat tiles, cumulative yield curves by season (all
  crops or one crop), weekly stacked columns by crop, a crop × season YoY table
  with % change, growing degree days by season, frost dates, monthly weather.
  **Yield value**: enter each crop's average market price per kg (or per lb)
  for each year, and the season's harvest gets an estimated value per crop and
  in total. Prices are typed in by hand; crops without a price for that year
  are left out of the total and counted as unpriced.
- **Settings** — location search (geocoded), units, currency symbol, backfill, crop colours,
  archive/rename/delete crops, manage varieties.
- Metric ⇄ imperial toggle (g/°C/mm vs oz·lb/°F/in). Everything is stored metric.
- Live updates between devices via server-sent events.

## Layout

```
app/          FastAPI backend
  main.py       routes            db.py        SQLite schema + CRUD
  models.py     Pydantic models   config.py    paths + GARDEN_* env vars
  weather.py    Open-Meteo fetch + daily scheduler
  analytics.py  YoY / season / GDD queries
  events.py     SSE pub/sub for live updates between devices
  importer.py   CSV import/export   seed.py    `python -m app.seed`
web/          index.html + app.js (no build step, no CDN dependencies)
tests/        pytest suite (API tests against a temp database)
data/         garden.db (created on first run)
deploy/       install.sh, garden.service, garden.env.example, backup.sh,
              homeassistant/garden.yaml
Dockerfile, compose.yaml   Docker image
```

## Run locally

```bash
python3 -m venv venv && venv/bin/pip install -r requirements.txt
venv/bin/python -m app.seed my-harvests.csv      # optional: import a CSV
venv/bin/uvicorn app.main:app --reload --timeout-graceful-shutdown 2 --port 8000
```

Open http://localhost:8000. Weather starts backfilling a couple of seconds after
boot (see the Weather tab's status line).

Run the tests:

```bash
venv/bin/pip install -r requirements-dev.txt
venv/bin/pytest
```

## Run with Docker

The [quick start](#quick-start) covers it. Open http://localhost:8000 (or
`http://<host-ip>:8000` from another device). To publish on port 80 instead, change the `ports:` line in `compose.yaml` to
`"80:8000"`. The container doesn't announce itself over mDNS, so `garden.local`
won't resolve unless you add a DNS entry for the host.

- **Data** lives in the `garden-data` volume, mounted at `/data`. A new
  install starts empty.
- **Configuration:** usually none. The location (and with it the time zone) is
  picked in the app. Anything else goes in an `environment:` block in
  `compose.yaml`, using the same `GARDEN_*` variables as
  [below](#configuration).
- **Updating:** `git pull && docker compose up -d --build`. The volume is kept.
- **Backups:** `docker compose exec garden deploy/backup.sh` writes to
  `/data/backups` inside the volume. To schedule it, put that command in the
  host's crontab. Copy the backups out with
  `docker compose cp garden:/data/backups ./backups`.
- **Restoring:** stop the app, then unpack a backup from the current folder
  into the volume with a one-off container. The container also removes stale
  WAL files and fixes ownership:

  ```bash
  docker compose stop
  docker compose run --rm --user root -v "$PWD:/restore" garden sh -c \
    'gunzip -c /restore/garden-YYYYMMDD-HHMMSS.db.gz > /data/garden.db &&
     rm -f /data/garden.db-wal /data/garden.db-shm && chown garden:garden /data/garden.db'
  docker compose start
  ```
- To keep data in a host folder instead of a named volume, use
  `./data-docker:/data` under `volumes:` and run `sudo chown 1000:1000 data-docker`
  first. The app runs as UID 1000 inside the container.

Without Compose:

```bash
docker build -t garden-tracker .
docker run -d --name garden --restart unless-stopped -p 8000:8000 \
  -v garden-data:/data garden-tracker
```

## Deploy to a Proxmox LXC

1. Create an unprivileged Debian 12 (or Ubuntu 24.04) container, hostname
   **garden**, on your LAN bridge. 1 core / 512 MB / 4 GB is plenty. Give it a
   fixed address, either a DHCP reservation on the router or a static IPv4 in
   Proxmox (Network tab), and set IPv6 to static/none unless you use it.
   Make sure it has outbound internet for the weather fetch.
2. Inside the container, as root:

   ```bash
   apt-get update && apt-get install -y git
   git clone https://github.com/rodavok/garden_tracker /opt/garden
   /opt/garden/deploy/install.sh
   systemctl enable --now garden
   ```

   (For a private repo, clone with a token or copy the folder in with `pct push`.)
3. Open **http://garden.local** from anything on the LAN. mDNS is provided by
   `avahi-daemon`, which the installer enables; Windows, macOS, iOS, Android and
   most Linux desktops resolve `.local` names out of the box. If your router or
   Pi-hole does local DNS instead, point `garden.local` (or any name) at the
   container's IP there.

   If `garden.local` stops resolving now and then, run
   `journalctl -u avahi-daemon -n 50` in the container. "fork() failed" means
   the process limit shared with other containers (the installer removes it);
   "host name conflict" means it renamed itself to `garden-2.local`.
4. Open the app, pick your location when it asks, and let the weather
   backfill run.

### Logging in and running commands

There are two users in the container:

- **root** is the only account you log in as, either at the Proxmox console or
  with `pct enter <CTID>` from the Proxmox host.
- **garden** runs the service and owns everything in `/opt/garden`. It has no
  password and a `nologin` shell on purpose, so it can't be logged in to.

Log in as root, then run anything that touches `/opt/garden` as garden with
`runuser -u garden -- <command>`. Running git, pip or the backup script as
plain root leaves root-owned files the service can't write. Git also refuses
with "detected dubious ownership". Don't add the `safe.directory` exception it
suggests; use `runuser` instead. For an interactive shell as garden, run
`runuser -u garden -s /bin/bash`.

### Updating

As root in the container:

```bash
cd /opt/garden
runuser -u garden -- deploy/backup.sh
runuser -u garden -- git pull --ff-only
runuser -u garden -- venv/bin/pip install -r requirements.txt
systemctl restart garden && systemctl status garden --no-pager
```

For a private repo, garden needs its own way in: an SSH deploy key in
`/home/garden/.ssh`, or, over HTTPS, a GitHub username and a personal access
token (not your password).

If `git pull` says the branches have diverged, the history on GitHub was
rewritten. Check that `runuser -u garden -- git status --short` prints nothing,
so there are no local edits to lose, then make the checkout match GitHub. The
database and backups are in `.gitignore` and aren't touched:

```bash
runuser -u garden -- git fetch && runuser -u garden -- git reset --hard origin/master
```

If root already ran git or pip in there, hand the files back with
`chown -R garden:garden /opt/garden`.

### Configuration

All optional. For the LXC install they go in `/etc/garden/garden.env` (see
`deploy/garden.env.example`); for Docker, in `compose.yaml`.

| Variable | Default | |
|---|---|---|
| `GARDEN_LAT`, `GARDEN_LON`, `GARDEN_LOCATION` | unset | pre-fill the location instead of picking it in the app |
| `GARDEN_TZ` | `UTC` | replaced by the picked location's time zone |
| `GARDEN_BACKFILL_START` | Jan 1 last year | how far back the first weather fetch reaches |
| `GARDEN_WEATHER_HOUR` | `6` | local hour of the daily weather refresh |
| `GARDEN_CURRENCY` | `$` | first-run currency symbol for crop prices (editable in Settings) |
| `GARDEN_WEATHER` | `1` | `0` = never contact Open-Meteo (manual weather entry still works) |
| `GARDEN_DATA`, `GARDEN_DB` | `data/`, `data/garden.db` | store the database elsewhere |

### Backups

`deploy/backup.sh` makes a consistent gzip copy of the SQLite file using the
online-backup API and prunes all but the newest `GARDEN_BACKUP_KEEP` (default
30). Nightly at 03:15:

```
15 3 * * * GARDEN_BACKUP_DIR=/mnt/backups/garden /opt/garden/deploy/backup.sh
```

(`crontab -u garden -e`). Run it by hand with
`runuser -u garden -- /opt/garden/deploy/backup.sh`. To restore, as root:

```bash
systemctl stop garden
cd /opt/garden && rm -f data/garden.db-wal data/garden.db-shm
gunzip -c data/backups/garden-….db.gz | runuser -u garden -- tee data/garden.db > /dev/null
systemctl start garden
```

## API

All under `/api`, JSON. Useful ones for scripting:

| Method | Path | |
|---|---|---|
| GET/POST | `/harvests` | filters: `season`, `crop_id`, `start`, `end`, `limit` |
| PATCH/DELETE | `/harvests/{id}` | |
| GET | `/harvests/last` | for "repeat last" |
| GET/POST, PATCH/DELETE | `/plantings`, `/plantings/{id}` | includes computed yield stats |
| GET/POST, PATCH/DELETE | `/crops`, `/varieties` | |
| GET | `/prices?season=` | average price per kg, one per crop per season |
| PUT/DELETE | `/prices/{crop_id}/{season}` | body `{"price_per_kg": 6.5, "notes": ""}` |
| GET | `/weather?start=&end=` | |
| PUT/DELETE | `/weather/{date}` | manual override / reset to auto |
| POST | `/weather/refresh`, `/weather/backfill` | |
| GET | `/stats/overview`, `/stats/season/{year}`, `/stats/pulse`, `/stats/cumulative?crop_id=`, `/stats/gdd` | `pulse` = "Season so far" card |
| GET | `/seasons` | years with data |
| GET/PATCH | `/settings` · GET `/geocode?q=` | location, backfill start, currency, weather status |
| POST | `/import/csv` (multipart `file`) · GET `/export.csv` | |
| GET | `/events` (SSE) · `/health` | |

Interactive docs at `/docs`.

## Home Assistant

[`deploy/homeassistant/garden.yaml`](deploy/homeassistant/garden.yaml) is a
Home Assistant [package](https://www.home-assistant.io/docs/configuration/packages/).
It polls `/api/stats/pulse` every 5 minutes and adds:

| Entity | State | Attributes |
|---|---|---|
| `sensor.garden_today` | grams picked today | `today_picks` |
| `sensor.garden_last_7_days` | grams in the last 7 days | |
| `sensor.garden_season` | season total | `prev_to_date_g`, `prev_total_g` |
| `sensor.garden_vs_last_year` | % change vs last year by the same date | |
| `sensor.garden_crops_to_check` | number of crops flagged "check" | `crops` (full per-crop list) |

It also adds an automation that sends a notification at 17:30 when any crop is
overdue, e.g. "Beans (4 days since last pick)".

1. In `configuration.yaml`, enable packages if you haven't already:

   ```yaml
   homeassistant:
     packages: !include_dir_named packages
   ```
2. Copy `garden.yaml` to `<config>/packages/garden.yaml` and change the two
   lines marked `CHANGE ME`: the URL (`http://<host-ip>:8000/...` for Docker)
   and the notify service (your phone's `notify.mobile_app_…`).
3. Developer Tools → YAML → Check configuration, then restart Home Assistant.

The weight sensors use the `weight` device class, so Home Assistant shows them
in ounces or pounds if your system uses imperial units. A dashboard card that
lists this season's crops:

```yaml
type: markdown
title: Garden
content: |
  {% set u = state_attr('sensor.garden_today', 'unit_of_measurement') %}
  **{{ states('sensor.garden_today') }} {{ u }} today** ·
  {{ states('sensor.garden_season') }} {{ u }} this season
  ({{ states('sensor.garden_vs_last_year') }}% vs last year)

  {% for c in state_attr('sensor.garden_crops_to_check', 'crops') or [] %}
  {%- if c.season_g > 0 %}
  - {{ c.name }}: {{ c.season_g }} g{{ ' ⚠ check' if c.due }}
  {%- endif %}
  {%- endfor %}
```

The app has no authentication, so don't expose it to the internet just so
Home Assistant Cloud or the companion app can reach it away from home. The
sensors work fine with Home Assistant polling it on the LAN.

## Notes

- Growing degree days use base 10 °C with the daily max capped at 30 °C.
- "Frost" = a day whose low is ≤ 0 °C. Last spring frost is the latest before
  July 1; first fall frost the earliest on/after July 1.
- The weather backfill starts at `backfill_start` (default January 1 of last
  year). Run it from an earlier date in Settings to compare more seasons.
- Open-Meteo's archive lags ~5 days; the last week is filled from the forecast
  API and corrected on later refreshes. Manually edited days are left alone.

## License

[MIT](LICENSE)
