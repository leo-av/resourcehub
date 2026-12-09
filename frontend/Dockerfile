# ==============================================================================
# ResourceHub Frontend — Dockerfile Multi-Stage (EXP-01 WebCliente / EXP-02 BackOffice)
# ==============================================================================
# Uso:
#   docker build --build-arg APP_NAME=web-cliente -f frontend/Dockerfile frontend
#   docker build --build-arg APP_NAME=backoffice  -f frontend/Dockerfile frontend
# ==============================================================================

FROM node:22-alpine AS builder
ARG APP_NAME=web-cliente
WORKDIR /frontend

COPY package.json package-lock.json tsconfig.base.json ./
COPY packages ./packages
COPY apps ./apps

RUN npm ci \
    && npm run build:shared \
    && npm run build --workspace="apps/${APP_NAME}"

FROM nginx:1.27-alpine AS runtime
ARG APP_NAME=web-cliente

COPY nginx.conf /etc/nginx/conf.d/default.conf
COPY --from=builder "/frontend/apps/${APP_NAME}/dist" /usr/share/nginx/html

EXPOSE 80
