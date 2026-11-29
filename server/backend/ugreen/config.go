package ugreen

const PasswordScope = "ugreen/connection/v1"

type ConnectionConfig struct {
	Host               string `json:"host"`
	Port               int    `json:"port"`
	Username           string `json:"username"`
	PasswordCiphertext []byte `json:"passwordCiphertext"`
	InsecureSkipVerify bool   `json:"insecureSkipVerify"`
	Revision           int64  `json:"revision"`
}

type ConfigStore interface {
	Get() (*ConnectionConfig, error)
	Save(*ConnectionConfig) error
}
