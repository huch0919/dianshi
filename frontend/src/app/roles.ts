export type AppRole = 'PARENT' | 'TEACHER' | 'OPS'

const ROLE_KEY = 'dianshi.role'

export function resolveRole(role: AppRole): AppRole {
  localStorage.setItem(ROLE_KEY, role)
  return role
}

export function currentRole(): AppRole {
  const stored = localStorage.getItem(ROLE_KEY)
  if (stored === 'TEACHER') return 'TEACHER'
  if (stored === 'OPS') return 'OPS'
  return 'PARENT'
}
