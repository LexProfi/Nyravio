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
      wget -q -O "/tmp/${package}.apk" "https://dl-cdn.alpinelinux.org/alpine/v3.24/main/x86_64/${package}-1.37.0-r35.apk"; \
    done; \
    echo 'a3b1ce37f7196f6996a01815b530cbabbef2240880d453302b5a6e5bc9f24dc2  /tmp/busybox.apk' | sha256sum -c -; \
    echo 'be137b9cc3e728ce2535d1f32eaeb7700865e7595562c61a2962913e21bf7b6e  /tmp/busybox-binsh.apk' | sha256sum -c -; \
    echo '80d68aab6e9dbab419e3c0b1db4ad09ba3bd383fcb70661508fc2f1a2625bbcf  /tmp/ssl_client.apk' | sha256sum -c -; \
    apk add --no-cache /tmp/busybox.apk /tmp/busybox-binsh.apk /tmp/ssl_client.apk; \
    rm /tmp/busybox.apk /tmp/busybox-binsh.apk /tmp/ssl_client.apk
COPY --from=build /out/usr/local/lib/postgresql/vector.so /usr/local/lib/postgresql/vector.so
COPY --from=build /out/usr/local/share/postgresql/extension/ /usr/local/share/postgresql/extension/
COPY db-entrypoint.sh /usr/local/bin/nyravio-db-entrypoint
COPY init-volume-marker.sh /docker-entrypoint-initdb.d/00-nyravio-volume-marker.sh
RUN chmod 755 /usr/local/bin/nyravio-db-entrypoint /docker-entrypoint-initdb.d/00-nyravio-volume-marker.sh
ENTRYPOINT ["nyravio-db-entrypoint"]
CMD ["postgres"]
