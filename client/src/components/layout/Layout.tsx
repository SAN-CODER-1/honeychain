import React from 'react'
import { Outlet } from 'react-router-dom'
import { Sidebar } from './Sidebar'
import { Topbar } from './Topbar'

export function Layout() {
  return (
    <div className="flex h-screen overflow-hidden bg-gray-50 bg-honey-pattern">
      {/* Sidebar */}
      <div className="hidden lg:flex lg:w-64 lg:shrink-0 border-r border-honey-100 bg-white">
        <Sidebar className="w-full" />
      </div>

      {/* Main content area */}
      <div className="flex-1 flex flex-col min-w-0 overflow-hidden">
        <Topbar />

        {/* Page outlet */}
        <main className="flex-1 overflow-y-auto">
          <div className="p-6 page-enter">
            <Outlet />
          </div>
        </main>
      </div>
    </div>
  )
}
