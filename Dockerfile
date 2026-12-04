# FamilyGuard production image: API + parent dashboard + child APK download, one container.
# Build context = repository root. PostgreSQL runs separately (e.g. a Dokploy PostgreSQL service).
#
# Required env at runtime: DATABASE_URL, JWT_SECRET (32+ random chars), PUBLIC_URL (https://your-domain)
# HTTPS is terminated by the reverse proxy (Dokploy's Traefik); the container listens on 8080.

# ---------- build stage ----------
FROM node:22-alpine AS build
WORKDIR /app

# Install dependencies first (cached unless package files change).
COPY apps/backend/package.json apps/backend/package-lock.json apps/backend/
RUN cd apps/backend && npm ci --no-fund --no-audit
COPY apps/dashboard/package.json apps/dashboard/package-lock.json apps/dashboard/
RUN cd apps/dashboard && npm ci --no-fund --no-audit

COPY apps/backend apps/backend
COPY apps/dashboard apps/dashboard
RUN cd apps/dashboard && npm run build \
 && cd ../backend && npm run build && npm prune --omit=dev --no-fund --no-audit

# ---------- runtime stage ----------
FROM node:22-alpine
ENV NODE_ENV=production \
    HOST=0.0.0.0 \
    PORT=8080 \
    TRUST_PROXY=true \
    DASHBOARD_DIR=/app/dashboard \
    DOWNLOADS_DIR=/app/release
# Google OAuth "Web application" client ID (public, not a secret; project familyguard-516615).
# A GOOGLE_CLIENT_ID set in Dokploy's Environment tab overrides this.
# Platform owner (sees the separate /admin site). Public contact email; can be overridden in Dokploy.
ENV ADMIN_EMAILS=nextechitsolutions.dev@gmail.com
ENV GOOGLE_CLIENT_ID=856200671362-fagm185e9s858ak16utomojc6i6mks6a.apps.googleusercontent.com
WORKDIR /app
COPY --from=build /app/apps/backend/package.json backend/package.json
COPY --from=build /app/apps/backend/node_modules backend/node_modules
COPY --from=build /app/apps/backend/dist backend/dist
COPY apps/backend/migrations backend/migrations
COPY --from=build /app/apps/dashboard/dist dashboard
# Ready-to-install child APK, served at /download/FamilyGuard-Child.apk
COPY release release

USER node
WORKDIR /app/backend
EXPOSE 8080
HEALTHCHECK --interval=30s --timeout=5s --start-period=30s --retries=3 \
  CMD wget -qO- http://127.0.0.1:8080/health >/dev/null || exit 1
# Database migrations run automatically at startup (advisory-locked, safe with restarts).
CMD ["node", "dist/main.js"]
