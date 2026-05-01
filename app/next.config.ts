import type { NextConfig } from "next";

const allowedDevOrigins = [
  "10.167.199.144",
  ...(process.env.MEDOS_LAN_IP ? [process.env.MEDOS_LAN_IP] : []),
].filter((origin, index, origins) => origins.indexOf(origin) === index);

const nextConfig: NextConfig = {
  turbopack: {},
  serverExternalPackages: ["pdfjs-dist"],
  allowedDevOrigins,
};

export default nextConfig;
