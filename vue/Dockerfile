# syntax=docker/dockerfile:1.7
# Multi-arch image (linux/amd64, linux/arm64):
#   docker buildx build --platform linux/amd64,linux/arm64 -t tokenized-cash-console vue/
# Static assets are built once on the build host; only nginx is per-architecture.

FROM --platform=$BUILDPLATFORM node:22-alpine AS build
WORKDIR /src
COPY package.json package-lock.json ./
RUN npm ci --no-audit --no-fund
COPY . .
RUN npm run build

# Unprivileged nginx (uid 101, listens on 8080). BACKEND_URL is the Spring Boot
# service, e.g. http://tokenized-cash-platform:8080 inside the cluster.
FROM nginxinc/nginx-unprivileged:1.29-alpine
ENV BACKEND_URL=http://tokenized-cash-platform:8080
COPY nginx/default.conf.template /etc/nginx/templates/default.conf.template
COPY --from=build /src/dist /usr/share/nginx/html
EXPOSE 8080
