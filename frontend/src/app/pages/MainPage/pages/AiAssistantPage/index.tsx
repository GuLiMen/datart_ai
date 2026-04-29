import React from 'react';
import { Button, Space, Typography } from 'antd';
import { useHistory } from 'react-router';
import { AIAssistantPanel } from 'app/components/AIAssistant';

export function AiAssistantPage() {
  const history = useHistory();
  return (
    <div style={{ padding: 16 }}>
      <div style={{ maxWidth: 1200, margin: '0 auto' }}>
        <Space direction="vertical" style={{ width: '100%' }} size={16}>
          <Space style={{ width: '100%', justifyContent: 'space-between' }}>
            <Typography.Title level={4} style={{ margin: 0 }}>
              AI 分析助手
            </Typography.Title>
            <Button onClick={() => history.goBack()}>返回</Button>
          </Space>
          <AIAssistantPanel chatHeight={'calc(100vh - 260px)'} />
        </Space>
      </div>
    </div>
  );
}

export default AiAssistantPage;

