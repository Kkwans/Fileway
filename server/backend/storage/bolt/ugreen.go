package bolt

import (
	"errors"

	fberrors "github.com/Kkwans/nas-file-browser/backend/errors"
	"github.com/Kkwans/nas-file-browser/backend/ugreen"
	"github.com/asdine/storm/v3"
)

type ugreenBackend struct{ db *storm.DB }

func (b ugreenBackend) Get() (*ugreen.ConnectionConfig, error) {
	config := new(ugreen.ConnectionConfig)
	err := get(b.db, "ugreen", config)
	if errors.Is(err, fberrors.ErrNotExist) {
		return nil, nil
	}
	if err != nil {
		return nil, err
	}
	return config, nil
}

func (b ugreenBackend) Save(config *ugreen.ConnectionConfig) error {
	return save(b.db, "ugreen", config)
}
