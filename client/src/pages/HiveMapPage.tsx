import React, { useMemo } from 'react'
import { Link } from 'react-router-dom'
import { MapPin, Hexagon, Radio } from 'lucide-react'
import { useHives } from '@/hooks/useData'
import {
  Badge, Card, CardHeader, CardTitle, EmptyState, ErrorBanner, PageHeader,
  SampleDataBadge, Skeleton,
} from '@/components/ui'

export default function HiveMapPage() {
  const { data: hives, loading, error } = useHives()

  const groups = useMemo(() => {
    const byApiary = new Map<string, { name: string; location: string; hives: typeof hives }>()
    for (const hive of hives) {
      const apiaryName = hive.apiary?.name ?? hive.apiary_id ?? 'Unassigned apiary'
      const key = hive.apiary_id ?? 'unassigned'
      const existing = byApiary.get(key)
      if (existing) {
        existing.hives.push(hive)
      } else {
        byApiary.set(key, {
          name: apiaryName,
          location: hive.apiary?.location ?? hive.location ?? '',
          hives: [hive],
        })
      }
    }
    return [...byApiary.values()]
  }, [hives])

  return (
    <div className="space-y-6">
      {error && <ErrorBanner message={error} />}
      <PageHeader
        title="Hive Map"
        description="Hives grouped by their apiary location. Coordinates are shown only when an apiary has them recorded."
      />

      {loading ? (
        <div className="grid grid-cols-1 md:grid-cols-2 gap-4">
          {[...Array(4)].map((_, index) => <Skeleton key={index} className="h-36" />)}
        </div>
      ) : hives.length === 0 ? (
        <Card>
          <EmptyState
            icon={<Hexagon size={40} />}
            title="No hives to map"
            description="Add a hive to an apiary and it will appear here."
          />
        </Card>
      ) : (
        <div className="grid grid-cols-1 md:grid-cols-2 gap-4">
          {groups.map(group => (
            <Card key={group.name + group.location}>
              <CardHeader>
                <div>
                  <CardTitle>{group.name}</CardTitle>
                  <p className="mt-1 flex items-center gap-1 text-xs text-gray-500">
                    <MapPin size={13} />
                    {group.location || 'No location recorded'}
                  </p>
                </div>
                <Badge variant="default">{group.hives.length} {group.hives.length === 1 ? 'hive' : 'hives'}</Badge>
              </CardHeader>
              <div className="space-y-2">
                {group.hives.map(hive => (
                  <Link
                    key={hive.id}
                    to={`/hives/${hive.id}`}
                    className="flex items-center justify-between gap-3 rounded-xl border border-gray-100 bg-gray-50 px-3 py-2 hover:border-honey-200 hover:bg-honey-50 transition-colors"
                  >
                    <div className="min-w-0">
                      <div className="flex items-center gap-2 text-sm font-medium text-gray-800">
                        <Hexagon size={14} className="shrink-0 text-honey-500" />
                        <span className="truncate">{hive.name}</span>
                        {hive.is_sample && <SampleDataBadge />}
                      </div>
                      <div className="mt-0.5 text-xs text-gray-400">{hive.hive_code}</div>
                    </div>
                    <div className="flex shrink-0 items-center gap-2">
                      {hive.device_id && <Radio size={14} className="text-sky-500" aria-label="Device assigned" />}
                      <Badge variant={hive.status === 'healthy' ? 'healthy' : hive.status === 'warning' ? 'warning' : hive.status === 'critical' ? 'critical' : 'inactive'}>
                        {hive.status}
                      </Badge>
                    </div>
                  </Link>
                ))}
              </div>
            </Card>
          ))}
        </div>
      )}
    </div>
  )
}
