import type { NextConfig } from "next";

const allowedDevOrigins = [
  "10.167.199.144",
  ...(process.env.MEDOS_LAN_IP ? [process.env.MEDOS_LAN_IP] : []),
].filter((origin, index, origins) => origins.indexOf(origin) === index);

// `output: "standalone"` only kicks in for the Docker production build
// (set by infra/Dockerfile.frontend). Local `next dev` stays untouched.
const standalone = process.env.NEXT_STANDALONE === "true";

const nextConfig: NextConfig = {
  turbopack: {},
  serverExternalPackages: ["pdfjs-dist"],
  allowedDevOrigins,
  ...(standalone ? { output: "standalone" as const } : {}),
  // In local dev (no nginx), proxy /api/* → backend on port 8002.
  // In production the Docker nginx layer intercepts /api/* before it
  // ever reaches this Next.js server, so these rewrites are a no-op there.
  ...(!standalone && {
    async rewrites() {
      return [
        {
          source: "/api/:path*",
          destination: "http://localhost:8002/:path*",
        },
      ];
    },
  }),
};

export default nextConfig;
