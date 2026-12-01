export type AppRole = 'PARENT' | 'TEACHER'

const ROLE_KEY = 'dianshi.role'

export function resolveRole(role: AppRole): AppRole {
  localStorage.setItem(ROLE_KEY, role)
  return role
}

export function currentRole(): AppRole {
  const stored = localStorage.getItem(ROLE_KEY)
  return stored === 'TEACHER' ? 'TEACHER' : 'PARENT'
}
