FROM node:22-bookworm-slim AS build
WORKDIR /app
COPY frontend/package*.json ./
RUN npm ci --no-audit --no-fund
COPY frontend/ .
ARG APP
RUN npm run build -- "$APP" && mv "/app/dist/$APP/browser" /site

FROM nginxinc/nginx-unprivileged:1.28-alpine
ARG APP
COPY infrastructure/nginx/${APP}.conf /etc/nginx/conf.d/default.conf
COPY infrastructure/nginx/headers.conf /etc/nginx/security-headers.conf
COPY --from=build /site /usr/share/nginx/html
