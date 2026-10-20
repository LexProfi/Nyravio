# Third-Party Notices

This file lists the third-party components distributed with Nyravio and their
respective licenses. Required license texts are provided in `licenses/third-party/`.

---

## Backend Runtime Dependencies

### Apache License 2.0

The following components are licensed under the Apache License, Version 2.0.
A copy of this license is included at `licenses/third-party/Apache-2.0.txt`.

- Spring Framework 7.0.9 — Copyright Pivotal, Inc. and contributors
- Spring Boot 4.1.1 — Copyright Pivotal, Inc. and contributors
- Spring Data 4.1.1 — Copyright Pivotal, Inc. and contributors
- Spring Security 7.1.1 — Copyright Pivotal, Inc. and contributors
- Jackson 3.1.5 / 2.21.x — Copyright FasterXML, LLC / tools.jackson contributors
- Apache Tomcat 11.0.24 — Copyright The Apache Software Foundation
- Netty 4.2.17.Final — Copyright The Netty Project
- Project Reactor 3.8.7 — Copyright Pivotal, Inc. and contributors
- Reactor Netty 1.3.7 — Copyright Pivotal, Inc. and contributors
- Micrometer 1.17.1 — Copyright Pivotal, Inc. and contributors
- Prometheus Client Java 1.7.0 — Copyright Prometheus contributors
- Flyway 12.4.0 (Community Edition) — Copyright Redgate Software Ltd
- HikariCP 7.0.2 — Copyright Brett Wooldridge
- Nimbus JOSE+JWT 10.3 — Copyright Connect2id Ltd
- OpenSAML 5.2.3 — Copyright OASIS and Shibboleth contributors
- Shibboleth Java Support 9.2.3 — Copyright Shibboleth Consortium
- Apache XML Security 3.0.6 — Copyright The Apache Software Foundation
- Apache Velocity Engine 2.4.1 — Copyright The Apache Software Foundation
- Apache Commons Lang 3.20.0 — Copyright The Apache Software Foundation
- Apache Commons Codec 1.21.0 — Copyright The Apache Software Foundation
- Apache HttpClient 5.6.4 — Copyright The Apache Software Foundation
- Apache HttpCore 5.4.3 — Copyright The Apache Software Foundation
- Google Guava 33.0.0 — Copyright Google LLC
- ByteBuddy 1.18.11 — Copyright Rafael Winterhalter
- Hibernate Validator 9.1.3.Final — Copyright Red Hat, Inc. and contributors
- SnakeYAML 2.6 — Copyright SnakeYAML contributors
- JBoss Logging 3.6.3.Final — Copyright Red Hat, Inc.
- Classmate 1.7.1 — Copyright FasterXML, LLC
- Cryptacular 1.3.0 — Copyright Middleware.io
- Dropwizard Metrics 4.2.39 — Copyright Coda Hale, Yammer Inc.
- Log4j API 2.25.5 — Copyright The Apache Software Foundation
- logstash-logback-encoder 8.0 — Copyright logfellow contributors
- JSpecify 1.0.1 — Copyright JSpecify contributors
- Google Error Prone Annotations 2.23.0 — Copyright Google LLC
- FindBugs JSR305 3.0.2 — Copyright The FindBugs Project
- Hibernate ORM 7.4.5.Final (hibernate-core, hibernate-platform) — Copyright Red Hat, Inc. and contributors

### MIT License

The following components are licensed under the MIT License.
A copy of this license is included at `licenses/third-party/MIT.txt`.

- SLF4J 2.0.18 — Copyright QOS.ch Sarl
- Bouncy Castle 1.84 (bcprov, bcpkix, bcutil) — Copyright The Legion of the Bouncy Castle Inc.
- Checker Framework Qual 3.55.1 — Copyright Checker Framework contributors

### BSD 2-Clause License

The following components are licensed under the BSD 2-Clause License.
A copy of this license is included at `licenses/third-party/BSD-2-Clause.txt`.

- PostgreSQL JDBC Driver 42.7.13 — Copyright PostgreSQL Global Development Group

### BSD 3-Clause License

The following components are licensed under the BSD 3-Clause License.
A copy of this license is included at `licenses/third-party/BSD-3-Clause.txt`.

- ANTLR4 Runtime 4.13.2 — Copyright Terence Parr and Sam Harwell
- JAXB Runtime 4.0.9 (jaxb-core, jaxb-runtime, txw2) — Copyright Eclipse Foundation
- Angus Activation 2.0.3 — Copyright Eclipse Foundation
- Jakarta Activation API 2.1.4 — Copyright Eclipse Foundation
- Jakarta XML Bind API 4.0.5 — Copyright Eclipse Foundation
- Jakarta Persistence API 3.2.0 — Copyright Eclipse Foundation — dual-licensed EPL-2.0 OR BSD-3-Clause; BSD-3-Clause selected

### Eclipse Public License 2.0

The following components are licensed under the Eclipse Public License, Version 2.0.
A copy of this license is included at `licenses/third-party/EPL-2.0.txt`.

Where dual-licensed, the license selected for this distribution is noted.

- Logback 1.5.38 (logback-classic, logback-core) — Copyright QOS.ch Sarl — dual-licensed EPL-2.0 OR LGPL-2.1-only; EPL-2.0 selected
- Jakarta Annotation API 3.0.0 — Copyright Eclipse Foundation — dual-licensed EPL-2.0 OR GPL-2.0-with-classpath-exception; EPL-2.0 selected
- Jakarta Transaction API 2.0.1 — Copyright Eclipse Foundation — dual-licensed EPL-2.0 OR GPL-2.0-with-classpath-exception; EPL-2.0 selected
- AspectJ 1.9.25.1 (aspectjweaver) — Copyright Eclipse Foundation — EPL-2.0

### CC0 1.0 / Public Domain

- Reactive Streams 1.0.4 — CC0-1.0 (public domain dedication)
- HdrHistogram 2.2.2 — BSD-2-Clause OR CC0-1.0

---

## Frontend Production Dependencies

All frontend dependencies that ship in the compiled browser bundle are MIT-licensed.

- Svelte 5.57.2 — Copyright Svelte contributors — MIT
- svelte-sonner 1.2.1 — Copyright Robert Soriano — MIT
- runed 0.28.0 — Copyright Thomas G. Lopes and Hunter Johnston — MIT
- clsx 2.1.1 — Copyright Luke Edwards — MIT

---

## Docker Base Image

The Docker runtime image is based on Eclipse Temurin 21 JRE on Alpine Linux.

- Eclipse Temurin (Adoptium) — Apache-2.0 (Temurin-specific), GPL-2.0-with-classpath-exception (OpenJDK)
- Alpine Linux base — musl libc (MIT), BusyBox (GPL-2.0-only), apk-tools (GPL-2.0-only), other system packages (mixed permissive/GPL-2.0)

Note: Alpine Linux is not uniformly MIT-licensed. Core utilities (BusyBox) and the
package manager (apk-tools) are GPL-2.0-only. The exact package inventory in the
runtime image should be verified against the built Docker image.

The PostgreSQL container (compose service) uses the official `postgres:16-alpine` image,
licensed under the PostgreSQL License (BSD-like permissive).

---

## Assets

- `favicon.svg` — Original work, Apache-2.0 (project license)

No third-party fonts, icons, images, or WASM binaries are distributed.

---

## SBOM

Machine-readable Software Bill of Materials (CycloneDX or SPDX format) will be
generated and included with formal release artifacts when the build pipeline
supports automated SBOM generation.

---

This notice file was generated from the actual resolved dependency trees of
Gradle (backend) and npm (frontend) as of the audit date. It covers the
source distribution and Docker image. It does not cover dependencies introduced
by downstream modifications.
