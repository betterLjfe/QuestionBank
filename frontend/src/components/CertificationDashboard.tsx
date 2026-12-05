import { t } from '../lib/i18n';
import { useEffect, useMemo, useState } from 'react';
import type { CatalogItem, Certification } from '../types';
import './certification-dashboard.css';

type Props = {
  catalog: CatalogItem[];
  certifications: Certification[];
  onCreateCertification: (certification: Omit<Certification, 'id'>) => Promise<void>;
  onOpenCertification: (certification: Certification) => void;
  onDeleteCertification: (id: string) => Promise<void>;
};

export default function CertificationDashboard({
  catalog,
  certifications,
  onCreateCertification,
  onOpenCertification,
  onDeleteCertification,
}: Props) {
  const [certification, setCertification] = useState({
    provider: '',
    code: '',
    name: '',
    version: '1.0',
  });
  const providers = useMemo(() => [...new Set(catalog.map(item => item.provider))], [catalog]);
  const codes = useMemo(
    () => catalog.filter(item => item.provider === certification.provider),
    [catalog, certification.provider],
  );
  const names = useMemo(
    () => codes.filter(item => item.code === certification.code),
    [codes, certification.code],
  );

  useEffect(() => {
    if (!certification.provider && providers[0]) {
      setCertification(current => ({ ...current, provider: providers[0] }));
    }
  }, [certification.provider, providers]);

  const submit = async (event: React.FormEvent) => {
    event.preventDefault();
    await onCreateCertification(certification);
  };
  const removeCertification = async (item: Certification) => {
    const confirmed = window.confirm(
      `Xóa ${item.name}? Chỉ có thể xóa khi không còn câu hỏi. Scenario, topic, lịch sử học và tiến trình thuộc chứng chỉ này cũng sẽ bị xóa.`,
    );
    if (confirmed) await onDeleteCertification(item.id);
  };

  return (
    <section className="grid">
      <div className="panel">
        <h2>{t('createCert')}</h2>
        <form onSubmit={submit}>
          <select
            required
            value={certification.provider}
            onChange={event => setCertification(current => ({
              ...current,
              provider: event.target.value,
              code: '',
              name: '',
            }))}
          >
            <option value="">{t('provider')}</option>
            {providers.map(provider => <option key={provider}>{provider}</option>)}
          </select>
          <select
            required
            value={certification.code}
            disabled={!certification.provider}
            onChange={event => setCertification(current => ({
              ...current,
              code: event.target.value,
              name: codes.find(item => item.code === event.target.value)?.name ?? '',
            }))}
          >
            <option value="">{t('code')}</option>
            {codes.map(item => <option key={item.code}>{item.code}</option>)}
          </select>
          <select
            required
            value={certification.name}
            disabled={!certification.code}
            onChange={event => setCertification(current => ({ ...current, name: event.target.value }))}
          >
            <option value="">{t('name')}</option>
            {names.map(item => <option key={item.name}>{item.name}</option>)}
          </select>
          <input
            value={certification.version}
            onChange={event => setCertification(current => ({ ...current, version: event.target.value }))}
          />
          <button disabled={!certification.name}>{t('createCert')}</button>
        </form>
      </div>
      <div className="panel">
        <h2>{t('certs')}</h2>
        <div className="cert-list">
          {certifications.map(item => (
            <div className="cert-row" key={item.id}>
              <button className="cert" onClick={() => onOpenCertification(item)}>
                <b>{item.name}</b>
                <small>{item.provider} · {item.code} · v{item.version}</small>
                <span>{t('open')}</span>
              </button>
              <button
                type="button"
                className="danger"
                onClick={() => void removeCertification(item)}
              >
                Delete
              </button>
            </div>
          ))}
        </div>
      </div>
    </section>
  );
}
