# Stage 1: build the static files. npm ci installs exactly what package-lock.json says.
# Keep this version in step with frontend/.nvmrc, package.json engines and check-node in the Makefile.
FROM node:26.15.0-alpine AS build
WORKDIR /app
COPY package.json package-lock.json .npmrc ./
RUN npm ci
COPY . .
RUN npm run build

# Stage 2: nginx serves them and proxies the public /api endpoints (docs/ui.md section 10).
FROM nginx:1.31.0-alpine
# The image's default.conf listens on 80, which a non-root user cannot bind. The entrypoint writes
# the generated default.conf into conf.d, so the nginx user needs to own it.
RUN rm /etc/nginx/conf.d/default.conf \
    && chown nginx:nginx /etc/nginx/conf.d \
    && rm -rf /usr/share/nginx/html/*
COPY nginx/nginx.conf /etc/nginx/nginx.conf
COPY nginx/templates /etc/nginx/templates
COPY --from=build /app/dist /usr/share/nginx/html

# Only ASSISTANT_URL is substituted (compose sets it); nginx's own $uri, $host stay.
ENV NGINX_ENVSUBST_FILTER=^ASSISTANT_URL$

USER nginx
EXPOSE 8080
# The frontend's health does not depend on the assistant.
HEALTHCHECK --interval=10s --timeout=3s --retries=5 CMD wget -q --spider http://127.0.0.1:8080/ || exit 1
