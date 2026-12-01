/** Wire shape of GET/PUT /api/me. Role, id and email are read-only. */
export interface UserProfile {
  id: string
  email: string
  full_name: string | null
  phone: string | null
  avatar_url: string | null
  role: string
  created_at: string
  updated_at: string
}

/** Only these fields may be sent to PUT /api/me. */
export interface ProfileUpdate {
  full_name?: string | null
  phone?: string | null
  avatar_url?: string | null
}
