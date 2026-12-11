//go:build !linux

package mediascan

func newPatrolEvents() patrolEvents { return nil }
