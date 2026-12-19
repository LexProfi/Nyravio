# Third-Party Notices

This file lists the third-party components distributed with Nyravio and their
respective licenses. Required license texts are provided in `licenses/third-party/`.
The packaged backend JAR inventory is at `licenses/third-party/backend-bundle.txt`;
the release workflow checks it against the application JAR and backend SBOM.

---

## Backend Runtime Dependencies

### Apache License 2.0

The following components are licensed under the Apache License, Version 2.0.
A copy of this license is included at `licenses/third-party/Apache-2.0.txt`.

- Spring Framework 7.0.11 — Copyright Pivotal, Inc. and contributors
- Spring Boot 4.1.3 — Copyright Pivotal, Inc. and contributors
- Spring Data 4.1.3 — Copyright Pivotal, Inc. and contributors
- Spring Security 7.1.3 — Copyright Pivotal, Inc. and contributors
- Jackson 3.1.8 (tools.jackson.core) — Copyright tools.jackson contributors
- Jackson 2.21.x (com.fasterxml.jackson.core, jackson-datatype-jsr310) — Copyright FasterXML, LLC
- Apache Tomcat 11.0.30 (tomcat-embed-core, el, websocket) — Copyright The Apache Software Foundation
- Netty 4.2.20.Final — Copyright The Netty Project
- Project Reactor 3.8.9 (reactor-core) — Copyright Pivotal, Inc. and contributors
- Reactor Netty 1.3.9 (reactor-netty-core, reactor-netty-http) — Copyright Pivotal, Inc. and contributors
- Micrometer 1.17.3 (micrometer-core, commons, observation, jakarta9) — Copyright Pivotal, Inc. and contributors
- Prometheus Client Java 1.7.0 (metrics-core, model, config, exposition-formats, tracer-common) — Copyright Prometheus contributors
- Flyway 12.4.0 (Community Edition) — Copyright Redgate Software Ltd
- HikariCP 7.0.2 — Copyright Brett Wooldridge
- Nimbus JOSE+JWT 10.11 — Copyright Connect2id Ltd
- OpenSAML 5.2.3 (core-api, core-impl, messaging-api, profile-api, saml-api, saml-impl, security-api, security-impl, soap-api, soap-impl, storage-api, xmlsec-api, xmlsec-impl) — Copyright OASIS and Shibboleth contributors
- Shibboleth Java Support 9.2.3 (shib-networking, shib-security, shib-support, shib-velocity) — Copyright Shibboleth Consortium
- Apache XML Security for Java 3.0.6 — Copyright The Apache Software Foundation
- Apache Velocity Engine 2.4.1 — Copyright The Apache Software Foundation
- Apache Commons Lang 3.20.0 — Copyright The Apache Software Foundation
- Apache Commons Codec 1.21.0 — Copyright The Apache Software Foundation
- Apache Commons Math 3.6.1 — Copyright The Apache Software Foundation
- Apache Commons Logging 1.3.6 — Copyright The Apache Software Foundation
- Apache HttpClient 5.6.5 (httpclient5, httpclient5-cache) — Copyright The Apache Software Foundation
- Apache HttpCore 5 (httpcore5, httpcore5-h2) — Copyright The Apache Software Foundation
- Google Guava 33.7.2-jre, failureaccess 1.0.3 and listenablefuture 9999.0-empty-to-avoid-conflict-with-guava — Copyright Google LLC
- ByteBuddy 1.18.17 — Copyright Rafael Winterhalter
- Hibernate ORM 7.4.15.Final (hibernate-core, hibernate-platform) and hibernate-models 1.1.2 — Copyright Red Hat, Inc. and contributors
- Hibernate Validator 9.1.6.Final — Copyright Red Hat, Inc. and contributors
- SnakeYAML 2.6 — Copyright SnakeYAML contributors
- JBoss Logging 3.6.3.Final — Copyright Red Hat, Inc.
- Classmate 1.7.3 — Copyright FasterXML, LLC
- Cryptacular 1.3.0 — Copyright Middleware.io
- Dropwizard Metrics 4.2.39 (metrics-core, metrics-json) — Copyright Coda Hale, Yammer Inc.
- Log4j API 2.25.5 — Copyright The Apache Software Foundation
- Log4j to SLF4J Bridge 2.25.5 — Copyright The Apache Software Foundation
- logstash-logback-encoder 8.0 — Copyright logfellow contributors
- Agrona 1.20.0 — Copyright Real Logic Limited
- JVector 4.0.2 — Copyright DataStax, Inc.
- JSpecify 1.0.1 — Copyright JSpecify contributors
- Google Error Prone Annotations 2.50.0 and j2objc-annotations 3.1 — Copyright Google LLC
- FindBugs JSR305 3.0.2 — Copyright The FindBugs Project
- Jakarta Inject API 2.0.1 — Copyright Eclipse Foundation
- Jakarta Validation API 3.1.1 — Copyright Eclipse Foundation

### MIT License

The following components are licensed under the MIT License.
A copy of this license is included at `licenses/third-party/MIT.txt`.

- SLF4J 2.0.20 (slf4j-api, jul-to-slf4j) — Copyright QOS.ch Sarl
- Checker Framework Qual 3.55.1 — Copyright Checker Framework contributors
- pgvector-java 0.1.6 — Copyright Andrew Kane
- jsoup 1.24.1 — Copyright Jonathan Hedley

### Bouncy Castle License

- Bouncy Castle 1.85 (bcprov-jdk18on, bcpkix-jdk18on, bcutil-jdk18on) — Copyright The Legion of the Bouncy Castle Inc. The license text from the 1.85 source release is included at `licenses/third-party/Bouncy-Castle-1.85.md`.

### BSD 2-Clause License

The following components are licensed under the BSD 2-Clause License.
A copy of this license is included at `licenses/third-party/BSD-2-Clause.txt`.

- PostgreSQL JDBC Driver 42.7.14 — Copyright PostgreSQL Global Development Group
- HdrHistogram 2.2.2 — Copyright Gil Tene, Michael Barker, Matt Warren and contributors — dual-licensed CC0-1.0 OR BSD-2-Clause; BSD-2-Clause selected. The included JAR's license text is at `licenses/third-party/HdrHistogram-2.2.2.txt`.

### BSD 3-Clause License

The following components are licensed under the BSD 3-Clause License.
A copy of this license is included at `licenses/third-party/BSD-3-Clause.txt`.

- ANTLR4 Runtime 4.13.2 — Copyright Terence Parr and Sam Harwell
- JAXB Runtime 4.0.9 (jaxb-core, jaxb-runtime, txw2) — Copyright Eclipse Foundation
- istack-commons-runtime 4.1.2 — Copyright Eclipse Foundation
- Angus Activation 2.0.3 — Copyright Eclipse Foundation
- Angus Mail 2.0.5 — Copyright Eclipse Foundation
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
- Jakarta Mail API 2.1.5 — Copyright Eclipse Foundation — dual-licensed EPL-2.0 OR GPL-2.0-with-classpath-exception; EPL-2.0 selected
- AspectJ 1.9.27 (aspectjweaver) — Copyright Eclipse Foundation — EPL-2.0

### MIT No Attribution

- Reactive Streams 1.0.4 — MIT-0. A copy is included at `licenses/third-party/MIT-0.txt`.

---

## Frontend Production Dependencies

The following entries identify major frontend dependency groups. The production
dependency tree also contains Apache-2.0, BSD-2-Clause, BSD-3-Clause, ISC,
Python-2.0 and Unlicense components. A copy of the MIT License is
included at `licenses/third-party/MIT.txt`.

The exact static browser bundle package inventory and upstream license texts
are included at `licenses/third-party/browser-bundle.txt`. The release workflow
checks that inventory against a build from the release source.

### Code Editor — CodeMirror

- @codemirror/autocomplete 6.x — Copyright Marijn Haverbeke and contributors
- @codemirror/commands 6.x — Copyright Marijn Haverbeke and contributors
- @codemirror/lang-cpp 6.x — Copyright Marijn Haverbeke and contributors
- @codemirror/lang-css 6.x — Copyright Marijn Haverbeke and contributors
- @codemirror/lang-go 6.x — Copyright Marijn Haverbeke and contributors
- @codemirror/lang-html 6.x — Copyright Marijn Haverbeke and contributors
- @codemirror/lang-java 6.x — Copyright Marijn Haverbeke and contributors
- @codemirror/lang-javascript 6.x — Copyright Marijn Haverbeke and contributors
- @codemirror/lang-json 6.x — Copyright Marijn Haverbeke and contributors
- @codemirror/lang-markdown 6.x — Copyright Marijn Haverbeke and contributors
- @codemirror/lang-python 6.x — Copyright Marijn Haverbeke and contributors
- @codemirror/lang-rust 6.x — Copyright Marijn Haverbeke and contributors
- @codemirror/lang-sql 6.x — Copyright Marijn Haverbeke and contributors
- @codemirror/lang-xml 6.x — Copyright Marijn Haverbeke and contributors
- @codemirror/language 6.x — Copyright Marijn Haverbeke and contributors
- @codemirror/search 6.x — Copyright Marijn Haverbeke and contributors
- @codemirror/state 6.x — Copyright Marijn Haverbeke and contributors
- @codemirror/view 6.x — Copyright Marijn Haverbeke and contributors

### Rich Text Editor — Tiptap

- @tiptap/core 3.x — Copyright Tiptap GmbH
- @tiptap/extension-image 3.x — Copyright Tiptap GmbH
- @tiptap/extension-link 3.x — Copyright Tiptap GmbH
- @tiptap/extension-placeholder 3.x — Copyright Tiptap GmbH
- @tiptap/extension-underline 3.x — Copyright Tiptap GmbH
- @tiptap/pm 3.x — Copyright Tiptap GmbH
- @tiptap/starter-kit 3.x — Copyright Tiptap GmbH
- tiptap-markdown 0.9.x — Copyright Yves Biener

### Visualization and Rendering

- chart.js 4.x — Copyright Chart.js Contributors
- mermaid 11.x — Copyright Knut Sveidqvist
- katex 0.18.x — Copyright Khan Academy and contributors
- shiki 4.x — Copyright Pine Wu and Anthony Fu
- qrcode 1.5.x — Copyright Ryan Day
- khroma 2.1.0 — Copyright Fabio Spampinato and Andrew Maney. Its exact MIT license is included at `licenses/third-party/khroma-2.1.0-MIT.txt`.

### Sanitization

- DOMPurify 3.x — Copyright Mario Heiderich and contributors — dual-licensed Apache-2.0 OR MPL-2.0; Apache-2.0 selected

### Framework and Utilities

- Svelte 5.x — Copyright Svelte contributors
- svelte-sonner 1.2.x — Copyright Robert Soriano

---

## Docker Base Image

The Docker runtime image is based on Eclipse Temurin 21 JRE on Alpine Linux.

- Eclipse Temurin (Adoptium) — Apache-2.0 (Temurin-specific), GPL-2.0-with-classpath-exception (OpenJDK)
- Alpine Linux base — musl libc (MIT), BusyBox (GPL-2.0-only), apk-tools (GPL-2.0-only), other system packages under their individual permissive, GPL, LGPL, MPL, and custom terms

Note: Alpine Linux is not uniformly MIT-licensed. Core utilities (BusyBox) and the
package manager (apk-tools) are GPL-2.0-only. The exact package inventory in the
runtime image is recorded from every shipped OCI layer in
`oci-layer-inventory.json`. A verified release package includes
`oci-corresponding-sources.tar.gz` with matching source archives, Alpine build
recipes and patches, OpenJDK source and Temurin build materials, and available
upstream legal files. `release-manifest.json` and `SHA256SUMS` bind these files
to the exact image archive. The source bundle is a versioned GitHub release
asset delivered alongside the Nyravio application image; it is retained with
that release, not only in a temporary CI diagnostic.

The initial alpha distributes only the Nyravio application image through GHCR.
The default Compose deployment builds separate PostgreSQL 16/pgvector 1.0.0
and Apache Tika 3.4.0.0 images from `deploy/pgvector/` and `deploy/tika/`.
Their upstream base images are pinned in the Dockerfiles. These images are
built locally by the operator and are not included in the Nyravio image or
release package. The release security gate still scans the exact locally built
default deployment images. Nyravio does not publish their binary layers in
the initial alpha.

---

## Assets

- `favicon.svg` — Original work, Apache-2.0 (project license)

### Fonts

KaTeX includes font files derived from multiple typefaces, distributed under the
SIL Open Font License, Version 1.1. A copy of this license is included at
`licenses/third-party/SIL-OFL-1.1.txt`.

The KaTeX font families bundled in the frontend build (woff2/woff/ttf) include
AMS, Caligraphic, Fraktur, Main, Math, SansSerif, Script, Size1–4 and
Typewriter. These are derived from Computer Modern (Donald Knuth, public domain),
AMS Euler (Hermann Zapf, SIL OFL 1.1) and other typefaces. See the KaTeX
repository for the full lineage and per-font copyright notices.

---

## SBOM

Machine-readable Software Bill of Materials (CycloneDX format) are generated by the
backend Gradle build (`cyclonedxBom` task) and the frontend npm build
(`@cyclonedx/npm` tool). These are included with formal release artifacts.

---

This file records the named dependencies and known assets. Complete notices and
license texts must be reconciled with each actual release artifact, including
the browser bundle and container images, before publication.
