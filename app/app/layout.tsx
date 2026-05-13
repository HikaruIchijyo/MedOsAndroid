import type { Metadata } from "next";
import { Suspense } from "react";
import "./globals.css";
import Sidebar from "@/components/layout/Sidebar";
import TopBar from "@/components/layout/TopBar";
import StatusBar from "@/components/layout/StatusBar";
import TabBarClient from "@/components/layout/TabBarClient";
import GlobalCommandCenter from "@/components/layout/GlobalCommandCenter";
import StudyTimerDock from "@/components/layout/StudyTimerDock";
import GlobalCardCreator from "@/components/layout/GlobalCardCreator";
import FirstAidSnippet from "@/components/firstaid/FirstAidSnippet";

export const metadata: Metadata = {
  title: "MedOS — Clinical Intelligence Platform",
  description: "AMBOSS-style medical reference: AI chat, 3D anatomy, disease library, clinical calculators",
};

export default function RootLayout({ children }: { children: React.ReactNode }) {
  return (
    <html lang="en" data-medos-app="true">
      <head>
        <link rel="preconnect" href="https://fonts.googleapis.com" />
        <link rel="preconnect" href="https://fonts.gstatic.com" crossOrigin="anonymous" />
        <link href="https://fonts.googleapis.com/css2?family=Fraunces:ital,opsz,wght@0,9..144,400;0,9..144,500;0,9..144,600;1,9..144,400&family=Inter:wght@400;500;600&family=JetBrains+Mono:wght@400;500&family=Newsreader:ital,opsz,wght@0,6..72,400;0,6..72,600;0,6..72,700;1,6..72,400&display=swap" rel="stylesheet" />
      </head>
      <body suppressHydrationWarning>
        <div className="shell-frame">
          <Suspense fallback={null}>
            <Sidebar />
          </Suspense>
          <TopBar />
          <main className="app-main" style={{
            gridRow: 2,
            gridColumn: 2,
            position: "relative",
            overflow: "hidden",
            display: "flex",
            flexDirection: "column",
          }}>
            <TabBarClient />
            {children}
          </main>
          <StatusBar />
          <GlobalCommandCenter />
        </div>
        <StudyTimerDock />
        <GlobalCardCreator />
        <FirstAidSnippet />
        <script src="/calc-runtime.js?v=20260512-mdcalc-live-v5" defer />
      </body>
    </html>
  );
}
