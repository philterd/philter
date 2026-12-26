# Philter

> [!NOTE]
> Philter 4.0 is API-only, with no built-in user interface. See [Upgrading](docs/docs/upgrading.md) to move from 3.x, whose latest release is `3.4.2`.

Philter is an API-based application to identify and manipulate (redact, pseudonymize, and more) PII, PHI, and other sensitive information.

Philter is built upon the open source PII and PHI redaction engine [Phileas](https://github.com/philterd/phileas). Philter provides an API on top of Phileas that allows for redaction and management of filtering policies.

Philter was released as open source under the Apache License, version 2.0, in July 2024 for version 2.6.0, but Philter dates back to 2019. See the [Changelog](CHANGELOG.md) for 4.0.0 and later, and the [Release Notes](https://github.com/philterd/philter/blob/main/RELEASE_NOTES.md) for earlier versions.

For Philter's User Guide please see https://philterd.github.io/philter/.

## Philter on the Cloud Marketplaces

Philter is available on the cloud marketplaces as a turnkey redaction solution. These cloud images are pre-configured and ready to be used immediately after launch.

* [Philter on the AWS Marketplace](https://aws.amazon.com/marketplace/pp/B07YVB8FFT?ref=_ptnr_philterd)
* [Philter on the Google Cloud Marketplace](https://console.cloud.google.com/marketplace/product/philterd-public/philter)
* [Philter on the Azure Marketplace](https://azuremarketplace.microsoft.com/en-us/marketplace/apps/philterdllc1687189098111.philter?tab=Overview)


## Building and Running Philter

Philter is built and run with Java 25. It is built with Maven:

```
mvn clean install
```

`mvn verify` also writes a test coverage report to `target/site/jacoco/index.html`, covering the unit
tests and the integration tests together.

Test application output (including expected error logs from failure-path tests) is saved to
`target/surefire-reports/*-output.txt` for unit tests and
`target/failsafe-reports/*-output.txt` for integration tests. Maven still prints test results,
failures, and failure stack traces in the build output. To stream application logs to the console
while debugging, add `-Dmaven.test.redirectTestOutputToFile=false` to your Maven command.

To run Philter:

```
./compose.sh
./compose.sh up
```

`compose.sh` passes its arguments through to `docker compose`, defaulting to `build`.

On its first run the script generates private credentials into `.env` and reuses them afterwards:

* `PHILTER_ENCRYPTION_KEY` encrypts sensitive data at rest. Keep it safe and use the same
  value across restarts and instances: Philter refuses to start without it, and data
  encrypted with it cannot be recovered if the key is lost or changed.
* `PHILTER_BOOTSTRAP_API_KEY` is seeded onto the `admin` user at first start. It is the
  only way to get a first credential, so Philter does not start without it until the admin
  has had an API key. It holds every scope: create narrower keys with it. To retire it, create a
  replacement administrator key with every scope and revoke the bootstrap key with that; a key
  cannot revoke itself or a key holding scopes it lacks.

The script stores these in an owner-readable `.env` file.

The bundled `docker-compose.yml` keeps Philter's data in a SQLite file, the default storage, in the `philter-data` volume. That suits a single Philter instance. To store the data in MongoDB, which several instances can share, run `./compose.sh -f docker-compose.mongodb.yml up` instead. Its MongoDB password is written in `docker-compose.mongodb.yml` rather than generated, so the stack comes up with nothing to set first; change it for a deployment holding real data. See [Database](docs/docs/database.md).

To supply these yourself, put them in `.env` before the first run and the script keeps them.

The bootstrap key can create further users and mint API keys for them over the API (`POST /api/users`, `POST /api/users/{username}/api-keys`). See [Users API](docs/docs/api_and_sdks/api/users_api.md).

Once the containers are running, submit text to Philter's API for redaction:

```
API_KEY=$(grep PHILTER_BOOTSTRAP_API_KEY .env | cut -d= -f2)

curl -k "https://localhost:8080/api/filter" --data "George Washington lives in 90210 and his SSN was 123-45-6789." -H "Content-type: text/plain" -H "Authorization: Bearer $API_KEY"
```

Philter has no built-in user interface: it is administered through its API. [Philter Workspace](https://philterd.github.io/philter-workspace/) ([repository](https://github.com/philterd/philter-workspace)), a separate web application, signs people in through Philter with their own username and password when password sign-in is enabled. See [Sign-in Security](docs/docs/sign_in_security.md).

Interactive API documentation (Swagger UI) is available at https://localhost:8080/swagger-ui/index.html.

Philter serves HTTPS using a self-signed certificate that it generates the first time it starts, so `curl` needs `-k`. See [TLS](https://philterd.github.io/philter/settings/#tls) for how to install your own certificate, or how to serve plain HTTP when a load balancer terminates TLS in front of Philter.

Philter uses a built-in in-memory cache by default and can be configured to use a shared Valkey/Redis cache for distributed deployments. See [Caching](https://philterd.github.io/philter/caching/) in the user documentation.

### Docker Images

Released versions are published to Docker Hub as [`philterd/philter`](https://hub.docker.com/r/philterd/philter/tags), tagged by version. There is no `latest` tag, so name the version you want:

```
docker pull philterd/philter:4.0.2
```

To run a released version without building anything, use `docker-compose.release.yml`. See [Quick Start with SQLite](docs/docs/quick_starts/quick_start_sqlite.md).

The `docker-compose.yml` in this repository builds the image from source instead, so it runs the code on your current branch.

## Community

Users and developers are welcome to join the [Philterd Slack workspace](https://philterd.ai/slack/) to ask questions, share feedback, and talk about Philter and the rest of the Philterd toolkit.

## License

As of Philter 2.6.0, Philter is licensed under the Apache License, version 2.0. Previous versions were under a proprietary license.

Copyright 2024-2026 Philterd, LLC. Copyright 2018-2023 Mountain Fog, Inc.
