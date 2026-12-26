FROM node:24-bookworm-slim AS deps
WORKDIR /srv/app
COPY package.json package-lock.json ./
RUN npm ci --omit=optional --no-audit --no-fund

FROM deps AS builder
COPY tsconfig.json ./
COPY src ./src
RUN npm run build && npm prune --omit=dev --omit=optional --no-audit --no-fund

FROM node:24-bookworm-slim
ENV NODE_ENV=production
WORKDIR /srv/app
COPY --from=builder /srv/app/node_modules ./node_modules
COPY --from=builder /srv/app/dist ./dist
COPY --from=builder /srv/app/openapi.json ./openapi.json
COPY migrations ./migrations
USER 10001:10001
CMD ["node","dist/main.js"]
