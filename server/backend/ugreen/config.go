package ugreen

const PasswordScope = "ugreen/connection/v1"

type ConnectionConfig struct {
	Host               string `json:"host"`
	Port               int    `json:"port"`
	Username           string `json:"username"`
	PasswordCiphertext []byte `json:"passwordCiphertext"`
	InsecureSkipVerify bool   `json:"insecureSkipVerify"`
	Revision           int64  `json:"revision"`
	// Set only after verifying the seconds-based recently_played protocol on
	// this connection and account. A connection PUT never imports this proof.
	ProgressVerification *ProgressVerification `json:"progressVerification,omitempty"`
}

type ProgressVerification struct {
	Revision int64 `json:"revision"`
	Viewer   uint  `json:"viewer"`
}

type ConfigStore interface {
	Get() (*ConnectionConfig, error)
	Save(*ConnectionConfig) error
}
