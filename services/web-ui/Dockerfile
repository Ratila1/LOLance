# syntax=docker/dockerfile:1.7

FROM node:20-alpine AS builder

WORKDIR /app
ENV CI=true

COPY package.json package-lock.json ./
RUN --mount=type=cache,target=/root/.npm \
    npm ci --no-audit --no-fund

COPY . .
RUN npm run build && test -s dist/index.html

FROM nginxinc/nginx-unprivileged:1.30.6-alpine AS runtime

USER root
RUN rm -rf /usr/share/nginx/html/*

COPY --chown=nginx:nginx nginx.conf /etc/nginx/conf.d/default.conf
COPY --from=builder --chown=nginx:nginx /app/dist/ /usr/share/nginx/html/

RUN find /usr/share/nginx/html -type f -exec chmod 0444 {} + \
 && find /usr/share/nginx/html -type d -exec chmod 0555 {} +

USER nginx

EXPOSE 8080

HEALTHCHECK --interval=10s --timeout=5s --start-period=5s --retries=5 \
    CMD wget -q -O /dev/null http://127.0.0.1:8080/ || exit 1
