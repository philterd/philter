# Quick Start with SQLite

By default Philter keeps all of its data in a single SQLite file, so a single Philter instance runs with no database server. Use it to evaluate Philter, or for a small, single-server, edge, or air-gapped deployment. Several instances behind a load balancer need MongoDB; see [High Availability](../high_availability.md). A deployment that outgrows one instance moves its data from SQLite to MongoDB with the `migrate-storage` command; see [Moving from SQLite to MongoDB](../database.md#moving-from-sqlite-to-mongodb).

The first two ways below run a released image from [Docker Hub](https://hub.docker.com/r/philterd/philter/tags), so there is nothing to build. The image is for Intel and AMD (`linux/amd64`) computers. On an ARM computer, such as a Mac with Apple silicon, Docker has to emulate it, which is slower.

## Create the keys

Philter does not start without an encryption key and a first API key. In an empty directory, generate both into a `.env` file that only you can read:

```
test -e .env || (umask 077; printf 'PHILTER_ENCRYPTION_KEY=%s\nPHILTER_BOOTSTRAP_API_KEY=sk_%s\n' \
  "$(openssl rand -base64 32)" "$(openssl rand -hex 16)" > .env)
```

The command leaves an existing `.env` file as it is. Back up `.env`, and use the same keys every time you start Philter: it does not start with a different encryption key, and data encrypted with a lost key cannot be recovered. See [Encryption](../settings.md#encryption).

## Run Philter with Docker Compose

In the same directory, download the Compose file and start Philter:

```
curl -fsSLO https://raw.githubusercontent.com/philterd/philter/4.0.2/docker-compose.release.yml
docker compose -f docker-compose.release.yml up -d
```

The file names the Philter version to run. To run another, set `PHILTER_VERSION` in `.env`. It keeps the database in a Docker volume, so the data survives the container being recreated, and limits the container to 6 GB of memory, which `PHILTER_MEMORY_LIMIT` changes. See [Memory](../system_requirements.md#memory).

## Run Philter with Docker

To run the image without Compose, pass the `.env` file and mount a volume for the data. There is no `latest` tag, so name the version:

```
docker run -d --name philter --platform linux/amd64 --restart unless-stopped --memory 6g \
  -p 8080:8080 \
  --env-file .env \
  -v philter-data:/opt/philter/data \
  philterd/philter:4.0.2
```

This volume is not the one Docker Compose uses, so changing from one method to the other starts with an empty database. Choose one and keep to it.

## Build Philter from source

To run the code on your current branch instead, use a clone of the [Philter repository](https://github.com/philterd/philter). This needs Java 25 and Maven:

```
mvn clean install
./compose.sh
./compose.sh up
```

On its first run, `compose.sh` generates the two keys into `.env` and reuses them afterwards. To run with MongoDB instead of SQLite, use `./compose.sh -f docker-compose.mongodb.yml up`.

## Try it out

Philter takes up to a minute to start. From the directory that has `.env`, set `API_KEY` to the bootstrap key, then redact some text:

```
API_KEY=$(grep PHILTER_BOOTSTRAP_API_KEY .env | cut -d= -f2)

curl -k "https://localhost:8080/api/filter" --data "His SSN was 123-45-6789." -H "Content-type: text/plain" -H "Authorization: Bearer $API_KEY"
```

The first request after Philter starts loads the person-name model and takes a few seconds. Later requests are fast.

Philter serves HTTPS with a self-signed certificate, so `curl` needs `-k`. See [TLS](../settings.md#tls).

## Next steps

* [SQLite storage](../database.md#sqlite): the single-instance limit, the files, and how to back them up.
* [Settings](../settings.md): `STORAGE_TYPE`, `SQLITE_PATH`, and everything else Philter reads from its environment.
