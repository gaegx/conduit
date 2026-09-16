import { useState } from 'react'

import { authTokenStorage } from './api/client'
import './App.css'
import { ConnectorDetailPage } from './pages/ConnectorDetailPage'
import { ConnectorsPage } from './pages/ConnectorsPage'
import { LoginPage } from './pages/LoginPage'

function App() {
  const [token, setToken] = useState(authTokenStorage.get())
  const [selectedConnectorId, setSelectedConnectorId] = useState<string | null>(null)

  if (!token) {
    return <LoginPage onLogin={setToken} />
  }

  return (
    <>
      <header className="app-header">
        <strong>Diploma Platform</strong>
        <button
          type="button"
          onClick={() => {
            authTokenStorage.clear()
            setSelectedConnectorId(null)
            setToken(null)
          }}
        >
          Logout
        </button>
      </header>
      {selectedConnectorId ? (
        <ConnectorDetailPage
          connectorId={selectedConnectorId}
          onBack={() => setSelectedConnectorId(null)}
        />
      ) : (
        <ConnectorsPage onSelectConnector={setSelectedConnectorId} />
      )}
    </>
  )
}

export default App
