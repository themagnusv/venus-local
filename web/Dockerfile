# The web UI: built from web/ (plus the licence texts), served by Caddy, which also passes /api to the
# server (same origin: the session cookie and the event stream just work). Build context: the repo root.
FROM --platform=$BUILDPLATFORM node:22-alpine AS build
WORKDIR /src/web
COPY web/package.json web/package-lock.json ./
RUN npm ci --no-audit --no-fund
WORKDIR /src
COPY web web
WORKDIR /src/web
# Types, lint and tests: a failing check fails the image.
RUN npm run check && npx vite build

FROM caddy:2-alpine
COPY web/Caddyfile /etc/caddy/Caddyfile
COPY --from=build /src/web/dist /srv
# The third-party notices and licence texts, linked from Server settings › About.
COPY LICENSE /srv/licenses/LICENSE.txt
COPY THIRD_PARTY_NOTICES.md /srv/licenses/
COPY LICENSES /srv/licenses/
EXPOSE 80
