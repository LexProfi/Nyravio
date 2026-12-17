FROM apache/tika:3.4.0.0@sha256:9f3e5bb9da4229a971a4839416b3204499f20668ee834fa741a6a7504bbea7bf
USER root
RUN apt-get update \
    && DEBIAN_FRONTEND=noninteractive apt-get install --yes --only-upgrade \
      'libc-bin=2.43-2ubuntu2.8' \
      'libc6=2.43-2ubuntu2.8' \
      'libc-gconv-modules-extra=2.43-2ubuntu2.8' \
      'passwd=1:4.17.4-2ubuntu3.2' \
    && test "$(dpkg-query -W -f='${Version}' libc6)" = '2.43-2ubuntu2.8' \
    && test "$(dpkg-query -W -f='${Version}' passwd)" = '1:4.17.4-2ubuntu3.2' \
    && apt-get clean \
    && rm -rf /var/lib/apt/lists/* /usr/bin/pebble
USER 35002:35002
