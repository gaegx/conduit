# syntax=docker/dockerfile:1
FROM node:22-alpine AS build
WORKDIR /app

COPY package.json package-lock.json ./
RUN npm ci

COPY index.html vite.config.ts tsconfig.json tsconfig.app.json tsconfig.node.json ./
COPY public ./public
COPY src ./src

# Empty bases → same-origin requests via nginx reverse proxy in the runtime image.
ARG VITE_PLATFORM_API_URL=
ARG VITE_ANALYTICS_API_URL=
ARG VITE_GRAFANA_URL=http://localhost:3001
ENV VITE_PLATFORM_API_URL=$VITE_PLATFORM_API_URL \
    VITE_ANALYTICS_API_URL=$VITE_ANALYTICS_API_URL \
    VITE_GRAFANA_URL=$VITE_GRAFANA_URL

RUN npm run build

FROM nginx:1.27-alpine
COPY nginx.conf /etc/nginx/conf.d/default.conf
COPY --from=build /app/dist /usr/share/nginx/html
EXPOSE 80
HEALTHCHECK --interval=10s --timeout=3s --retries=10 \
  CMD wget -qO- http://127.0.0.1/healthz || exit 1
