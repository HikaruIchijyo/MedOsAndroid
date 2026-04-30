"use client";
import dynamic from "next/dynamic";

// Dynamic import must live in a Client Component when ssr:false is needed.
const TabBar = dynamic(() => import("@/components/layout/TabBar"), { ssr: false });

export default function TabBarClient() {
  return <TabBar />;
}
