FROM postgres:16.16-alpine3.24@sha256:39c81b2e7ff2cfdfbe6397eb75bffe03963fe596e17cfe73c0836fc6a8a79ca3 AS build
RUN apk add --no-cache 'build-base=0.5-r4' 'llvm22-dev=22.1.3-r1' 'clang22=22.1.3-r2' \
    && mkdir -p /src \
    && wget -q -O /tmp/pgvector.tar.gz https://github.com/pgvector/pgvector/archive/5ffa949c3f286ec8fe3b37ec4c17dd24d2522afc.tar.gz \
    && echo 'da29e434fa3eca443878bd6f7995b1ed9479130185a83d5e8dd7214e940dc247  /tmp/pgvector.tar.gz' | sha256sum -c - \
    && tar -xzf /tmp/pgvector.tar.gz -C /src \
    && mv /src/pgvector-5ffa949c3f286ec8fe3b37ec4c17dd24d2522afc /src/pgvector \
    && rm /tmp/pgvector.tar.gz \
    && make -C /src/pgvector \
    && make -C /src/pgvector DESTDIR=/out install

FROM postgres:16.16-alpine3.24@sha256:39c81b2e7ff2cfdfbe6397eb75bffe03963fe596e17cfe73c0836fc6a8a79ca3
RUN set -eu; \
    for package in busybox busybox-binsh ssl_client; do \
      wget -q -O "/tmp/${package}.apk" "https://dl-cdn.alpinelinux.org/alpine/v3.24/main/x86_64/${package}-1.37.0-r34.apk"; \
    done; \
    echo '2e1cdc1b658f482e97ce8d58edea938e3673f6a2bea9055d12db7166948181ef  /tmp/busybox.apk' | sha256sum -c -; \
    echo '75f91880569d1342c8a88fb053892e9b549eca0343dd87b9f121a40e7d8c0a88  /tmp/busybox-binsh.apk' | sha256sum -c -; \
    echo 'c597b511431c129f2e3b942560e345da52a7bfcb800dd89082b6a9b75224e66e  /tmp/ssl_client.apk' | sha256sum -c -; \
    apk add --no-cache /tmp/busybox.apk /tmp/busybox-binsh.apk /tmp/ssl_client.apk; \
    rm /tmp/busybox.apk /tmp/busybox-binsh.apk /tmp/ssl_client.apk
COPY --from=build /out/usr/local/lib/postgresql/vector.so /usr/local/lib/postgresql/vector.so
COPY --from=build /out/usr/local/share/postgresql/extension/ /usr/local/share/postgresql/extension/
COPY db-entrypoint.sh /usr/local/bin/nyravio-db-entrypoint
COPY init-volume-marker.sh /docker-entrypoint-initdb.d/00-nyravio-volume-marker.sh
RUN chmod 755 /usr/local/bin/nyravio-db-entrypoint /docker-entrypoint-initdb.d/00-nyravio-volume-marker.sh
ENTRYPOINT ["nyravio-db-entrypoint"]
CMD ["postgres"]
